import json
import re
import httpx
from fastapi import APIRouter, HTTPException, UploadFile, File, Form
from fastapi.responses import StreamingResponse
from typing import Optional
from app.core.config import (
    ELEVENLABS_API_KEY,
    ELEVENLABS_VOICE_ID,
    GROQ_MODEL,
    el_client,
    groq_client,
    raw_groq_client,
    transcribe_audio_elevenlabs,
)
from app.schemas import VoiceRouterResponse

router = APIRouter()

MAX_AUDIO_BYTES = 15 * 1024 * 1024
_VOICE_ID_RE = re.compile(r"^[A-Za-z0-9]{10,40}$")
_MAX_TTS_CHARS = 4000


async def _read_audio_with_limit(file: UploadFile, max_bytes: int = MAX_AUDIO_BYTES) -> bytes:
    """Lee un archivo de audio en bloques aplicando el límite máximo permitido (HTTP 413 si excede)."""
    chunks: list[bytes] = []
    total = 0
    while True:
        chunk = await file.read(1024 * 1024)
        if not chunk:
            break
        total += len(chunk)
        if total > max_bytes:
            raise HTTPException(status_code=413, detail="Archivo de audio excede el límite de 15 MB.")
        chunks.append(chunk)
    return b"".join(chunks)


def _transcribe_audio(file_name: str, file_content: bytes, prompt: str, language: str = "es") -> str:
    """Transcribe audio con ElevenLabs STT (scribe_v1) o Groq Whisper si está configurado."""
    if ELEVENLABS_API_KEY:
        return transcribe_audio_elevenlabs(file_name, file_content, language=language)
    if raw_groq_client is not None:
        return raw_groq_client.audio.transcriptions.create(
            file=(file_name, file_content),
            model="whisper-large-v3",
            prompt=prompt,
            response_format="text",
            language=language,
            temperature=0.0,
        )
    raise RuntimeError("No hay proveedor STT configurado (ELEVENLABS_API_KEY o GROQ_API_KEY).")

@router.get("/tts")
async def text_to_speech(text: str, voice_id: Optional[str] = None):
    """
    Convierte texto a voz usando ElevenLabs. Si ElevenLabs falla (por restricciones de IP en Cloud Run),
    realiza un fallback automático a edge-tts para mantener calidad premium sin costo.
    """
    if voice_id is not None and not _VOICE_ID_RE.match(voice_id):
        raise HTTPException(status_code=400, detail="voice_id inválido.")
    final_voice_id = voice_id or ELEVENLABS_VOICE_ID
    if not _VOICE_ID_RE.match(final_voice_id or ""):
        raise HTTPException(status_code=400, detail="voice_id inválido.")
    text = (text or "")[:_MAX_TTS_CHARS]
    
    if ELEVENLABS_API_KEY and ELEVENLABS_API_KEY != "your_key_here":
        try:
            async with httpx.AsyncClient(timeout=20.0) as client:
                resp = await client.post(
                    f"https://api.elevenlabs.io/v1/text-to-speech/{final_voice_id}",
                    headers={"xi-api-key": ELEVENLABS_API_KEY, "Content-Type": "application/json"},
                    json={"text": text, "model_id": "eleven_multilingual_v2"},
                )
            if resp.status_code == 200 and resp.content:
                return StreamingResponse(iter([resp.content]), media_type="audio/mpeg")
            import logging
            logging.error("Error en TTS ElevenLabs HTTP %s: %s", resp.status_code, resp.text[:200])
        except Exception as e:
            import logging
            logging.error("Error en TTS ElevenLabs (fallback a edge-tts): %s", str(e))
            
    # --- FALLBACK A EDGE-TTS (Voz neuronal de Microsoft, alta calidad y gratis) ---
    try:
        import edge_tts
        voice = "es-ES-ElviraNeural" 
        communicate = edge_tts.Communicate(text, voice)
        
        async def edge_generator():
            async for chunk in communicate.stream():
                if chunk["type"] == "audio":
                    yield chunk["data"]
                
        return StreamingResponse(edge_generator(), media_type="audio/mpeg")
    except Exception as e:
        import logging
        logging.error("Error en TTS Edge: %s", str(e))
        raise HTTPException(status_code=500, detail=f"Error generando audio: {str(e)}")


@router.post("/stt")
async def speech_to_text(file: UploadFile = File(...)):
    """
    Recibe un archivo de audio (ej. webm) y lo transcribe usando ElevenLabs STT o Groq Whisper.
    """
    try:
        file_name = file.filename or "audio.webm"
        file_content = await _read_audio_with_limit(file)

        if not ELEVENLABS_API_KEY and not raw_groq_client:
            raise HTTPException(status_code=400, detail="Proveedor STT no configurado.")

        transcription = _transcribe_audio(
            file_name=file_name,
            file_content=file_content,
            prompt="Transcribe el siguiente audio en español.",
            language="es",
        )
        return {"text": transcription}
    except HTTPException:
        raise
    except Exception as e:
        import logging
        logging.error("Error en STT Whisper: %s", str(e))
        raise HTTPException(status_code=500, detail=f"Error al procesar audio: {str(e)}")


def _load_dynamic_policy_catalog(tenant_id: Optional[str]) -> list[dict]:
    """Carga catálogo vivo de políticas activas desde MongoDB aislado por tenant."""
    try:
        from database import get_db
        db = get_db()
        if db is not None:
            query: dict = {"estaActiva": True}
            if tenant_id:
                query["tenantId"] = tenant_id
            docs = list(db["politicas_negocio"].find(query, {"_id": 1, "nombre": 1, "descripcion": 1}).limit(50))
            if docs:
                return [
                    {
                        "id": str(d.get("_id")),
                        "nombre": d.get("nombre") or "Trámite",
                        "desc": d.get("descripcion") or "Flujo corporativo BPM",
                    }
                    for d in docs
                ]
    except Exception:
        pass
    return []


@router.post("/mobile/voice-router", response_model=VoiceRouterResponse)
async def mobile_voice_router(
    file: UploadFile = File(...),
    tenant_id: Optional[str] = Form(None),
    tenantId: Optional[str] = Form(None),
):
    """
    Recibe un audio del celular, transcribe con Whisper/ElevenLabs
    y usa el catálogo real de políticas activas en MongoDB para inferir el 'politicaId'.
    """
    if not groq_client:
        raise HTTPException(status_code=400, detail="Groq no configurado.")

    try:
        file_name = file.filename or "voice_query.m4a"
        file_content = await _read_audio_with_limit(file)

        transcription = _transcribe_audio(
            file_name=file_name,
            file_content=file_content,
            prompt="Transcribe el siguiente audio de un cliente de la cooperativa en español latino.",
            language="es",
        )

        effective_tenant = tenant_id or tenantId
        catalogo_politicas = _load_dynamic_policy_catalog(effective_tenant)
        if not catalogo_politicas:
            raise HTTPException(status_code=404, detail="No hay políticas activas disponibles para enrutar en este tenant.")
        
        system_prompt = f"""Eres el cerebro enrutador del sistema BPM Inteligente.
Analiza la siguiente transcripción de un cliente e infiere la intención.
Compara la intención contra este catálogo de trámites disponibles:
{json.dumps(catalogo_politicas, ensure_ascii=False)}

RESPONDE ÚNICAMENTE CON UN JSON EN ESTE FORMATO ESTRICTO:
{{"politicaId": "AQUÍ_EL_ID", "intencionDetectada": "Breve descripción", "confianza": 0.99}}
Si no tiene sentido con ninguna, usa "politicaId": "UNKNOWN".
"""

        response = groq_client.chat.completions.create(
            model=GROQ_MODEL,
            messages=[
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": transcription},
            ],
            temperature=0.0,
            response_format={"type": "json_object"}
        )
        
        result = json.loads(response.choices[0].message.content)
        
        return VoiceRouterResponse(
            politicaId=result.get("politicaId", "UNKNOWN"),
            intencionDetectada=result.get("intencionDetectada", "Trámite General"),
            confianza=float(result.get("confianza", 0.5))
        )
        
    except HTTPException:
        raise
    except Exception as e:
        import logging
        logging.error("Error NLP Voice Router: %s", str(e))
        raise HTTPException(status_code=500, detail=f"Error analizando voz: {str(e)}")


@router.post("/forms/voice-fill")
async def voice_fill_form(
    file: UploadFile = File(...),
    fields: str = Form(...),  # JSON string of fields metadata
    local_transcription: str = Form(None)
):
    """
    Recibe un audio de dictado de voz, lo transcribe usando Whisper,
    y usa Groq NLP para extraer estructuradamente la información de los campos del formulario.
    """
    try:
        file_name = file.filename or "form_voice.webm"
        file_content = await _read_audio_with_limit(file)

        if not groq_client:
            raise HTTPException(status_code=400, detail="Groq no configurado.")
        
        transcription = ""
        try:
            if file_content and len(file_content) > 0:
                transcription = _transcribe_audio(
                    file_name=file_name,
                    file_content=file_content,
                    prompt="Transcribe el siguiente audio en español donde un usuario describe datos de un formulario de inspección o trámite.",
                    language="es",
                )
        except Exception as whisper_err:
            import logging
            logging.warning("Fallo en la transcripción STT: %s. Intentando usar transcripción local.", str(whisper_err))
            if not local_transcription or not local_transcription.strip():
                raise whisper_err
        
        if not transcription or not transcription.strip():
            if local_transcription and local_transcription.strip():
                transcription = local_transcription
            else:
                raise HTTPException(status_code=400, detail="No se pudo obtener la transcripción del audio y tampoco se proveyó una transcripción local.")
        
        try:
            fields_schema = json.loads(fields)
        except Exception:
            raise HTTPException(status_code=400, detail="El campo 'fields' debe ser un JSON válido.")
        
        system_prompt = f"""Eres un motor de extracción de datos por inteligencia artificial de alta precisión.
Tu trabajo es procesar la siguiente transcripción de voz de un usuario y rellenar un formulario estructurado.

Esquema del formulario (Lista de campos a rellenar):
{json.dumps(fields_schema, ensure_ascii=False, indent=2)}

Reglas de extracción:
1. Extrae únicamente los valores solicitados en el esquema.
2. Cada campo en el esquema tiene un 'name' (nombre de la variable) y un 'type' (tipo de dato, ej: number, string, boolean).
3. Asegúrate de convertir los valores al tipo de dato correcto. Si es boolean, responde true/false. Si es number, responde con el número correspondiente.
4. Si un valor no se menciona o no se puede inferir con certeza, usa null.
5. Devuelve ÚNICAMENTE un objeto JSON plano donde las claves sean los 'name' del esquema y los valores sean los datos extraídos.
6. NO incluyas ninguna explicación, texto adicional, ni bloques de código de markdown. Solo el JSON plano.
7. CRÍTICO: Si un campo tiene una lista de 'options', el valor extraído DEBE ser EXACTAMENTE una de esas opciones. Si el usuario usa un sinónimo (ej: dice "positiva" y las opciones son ["Aprobado", "Rechazado"]), infiere y mapea a la opción correcta ("Aprobado"). NUNCA devuelvas un valor que no esté en la lista de options si esta existe.
"""

        response = groq_client.chat.completions.create(
            model=GROQ_MODEL,
            messages=[
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": f"Transcripción del usuario: \"{transcription}\""},
            ],
            temperature=0.0,
            response_format={"type": "json_object"}
        )
        
        extracted_values = json.loads(response.choices[0].message.content)
        
        return {
            "transcription": transcription,
            "values": extracted_values
        }
        
    except HTTPException:
        raise
    except Exception as e:
        import logging
        logging.error("Error en voice-fill: %s", str(e))
        raise HTTPException(status_code=500, detail=f"Error en auto-llenado por voz: {str(e)}")
