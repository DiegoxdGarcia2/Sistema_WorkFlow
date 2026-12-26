import json
import re
from fastapi import APIRouter, HTTPException
from app.core.config import groq_client, GROQ_MODEL
from app.schemas import (
    AiCommandRequest,
    AiActionResponse,
    AiAction,
    AiAssignRequest,
    ConversationalAssistantRequest,
    ConversationalAssistantResponse,
    ASSISTANT_SYSTEM_PROMPT,
    CONVERSATIONAL_DESIGNER_PROMPT,
)

router = APIRouter()


def _fallback_conversational(req: ConversationalAssistantRequest) -> ConversationalAssistantResponse:
    text = (req.instruccion or "").strip()
    low = text.lower()
    acciones: list[AiAction] = []

    if any(k in low for k in ("hola", "buenos", "buenas", "como estas", "qué puedes hacer", "ayuda")):
        return ConversationalAssistantResponse(
            explicacion="Saludo e introducción del copiloto BPM.",
            respuestaConversacional=(
                "¡Hola! Soy tu copiloto conversacional BPMN. Cuéntame paso a paso cómo funciona tu trámite "
                "o pídeme agregar áreas, tareas, decisiones o agentes IA y los iré dibujando en el lienzo mientras charlamos."
            ),
            acciones=[],
            sugerencias=[
                "Crear flujo de aprobación de compras",
                "Agregar una calle de Contabilidad",
                "Añadir un Agente IA de validación",
            ],
            necesitaConfirmacion=False,
            preguntaClarificacion="¿De qué proceso o trámite te gustaría empezar a diagramar hoy?",
        )

    if any(w in low for w in ("calle", "área", "area", "departamento", "carril")):
        m = re.search(r"(?:calle|área|area|departamento|carril)\s+(?:de\s+|llamad[oa]\s+)?([a-záéíóúñ0-9\s]{2,35})", low)
        nombre = m.group(1).strip().title() if m else "Nueva Área"
        acciones.append(AiAction(tipo="CREAR_CALLE", params={"nombre": nombre, "color": "#6366f1"}))
        return ConversationalAssistantResponse(
            explicacion=f"Creación de carril '{nombre}'.",
            respuestaConversacional=f"Listo, acabo de crear el carril {nombre} en el diagrama. ¿Qué actividad va dentro de esta área?",
            acciones=acciones,
            sugerencias=[f"Agregar tarea en {nombre}", "Añadir decisión de aprobación", "Conectar con Inicio"],
        )

    if any(w in low for w in ("tarea", "actividad", "paso", "revisión", "revision", "aprobación", "aprobacion")):
        acciones.append(AiAction(tipo="CREAR_NODO", params={"tipo": "TAREA", "nombre": "Revisión y Aprobación"}))
        return ConversationalAssistantResponse(
            explicacion="Creación de actividad BPM.",
            respuestaConversacional="Agregué la tarea 'Revisión y Aprobación' al lienzo. ¿Con qué nodo la conectamos?",
            acciones=acciones,
            sugerencias=["Agregar decisión después", "Conectar con Fin", "Añadir validación por Agente IA"],
        )

    return ConversationalAssistantResponse(
        explicacion="Asistente en modo conversacional determinista.",
        respuestaConversacional=(
            f"Recibí tu idea sobre '{text[:80]}'. Puedo ayudarte a crear áreas, tareas humanas, compuertas de decisión o nodos de IA. "
            "Dime qué primer paso ocurre en el proceso."
        ),
        acciones=[],
        sugerencias=["Agregar Inicio y Recepción", "Crear carril de Gerencia", "Agregar compuerta de decisión"],
        preguntaClarificacion="¿Qué área o departamento inicia este trámite?",
    )


@router.post("/assistant/converse", response_model=ConversationalAssistantResponse)
async def assistant_converse(request: ConversationalAssistantRequest):
    """
    Modo conversacional estilo ChatGPT (Chat + Voz continua) que mantiene historial multi-turno
    y actualiza el diagrama BPMN en tiempo real mientras conversa con el diseñador.
    """
    if not groq_client:
        return _fallback_conversational(request)

    try:
        context_str = ""
        if request.contexto:
            context_str = f"\n\nEstado actual del diagrama BPMN:\n{json.dumps(request.contexto, ensure_ascii=False, default=str)[:8000]}"

        mode_hint = (
            "\nMODO VOZ ACTIVO: Tu 'respuestaConversacional' será leída en voz alta; sé breve, amigable y sin símbolos Markdown."
            if (request.mode or "").upper() == "VOICE"
            else "\nMODO CHAT ACTIVO: Responde claro y colaborativo en español."
        )

        messages = [{"role": "system", "content": CONVERSATIONAL_DESIGNER_PROMPT + mode_hint + context_str}]
        for item in (request.historial or [])[-12:]:
            role = "assistant" if item.role == "assistant" else "user"
            if item.content and item.content.strip():
                messages.append({"role": role, "content": item.content.strip()})
        messages.append({"role": "user", "content": request.instruccion})

        response = groq_client.chat.completions.create(
            model=GROQ_MODEL,
            messages=messages,
            temperature=0.25,
            response_format={"type": "json_object"},
            max_tokens=1400,
        )
        content = response.choices[0].message.content
        parsed = json.loads(content)

        raw_actions = parsed.get("acciones") or []
        acciones = [AiAction(**a) for a in raw_actions if isinstance(a, dict) and "tipo" in a]
        sugerencias = [str(s) for s in (parsed.get("sugerencias") or [])[:4] if s]
        explicacion = str(parsed.get("explicacion") or "Diagrama actualizado.")
        respuesta = str(parsed.get("respuestaConversacional") or explicacion)

        return ConversationalAssistantResponse(
            explicacion=explicacion,
            respuestaConversacional=respuesta,
            acciones=acciones,
            sugerencias=sugerencias,
            necesitaConfirmacion=bool(parsed.get("necesitaConfirmacion", False)),
            preguntaClarificacion=parsed.get("preguntaClarificacion"),
        )
    except Exception:
        return _fallback_conversational(request)

@router.post("/assistant/prompt", response_model=AiActionResponse)
async def assistant_prompt(request: AiCommandRequest):
    """
    Procesa instrucciones del diseñador BPM usando Groq.
    Retorna JSON estructurado con acciones para el canvas.
    NO usa streaming (el frontend necesita el JSON completo).
    """
    if not groq_client:
        return AiActionResponse(
            explicacion="API Key de Groq no configurada. Configura GROQ_API_KEY en el archivo .env del microservicio.",
            acciones=[AiAction(tipo="NOT_SUPPORTED", params={"razon": "GROQ_API_KEY no configurada en el microservicio Python."})],
        )

    try:
        # Construir contexto del diagrama si existe
        context_str = ""
        if request.contexto:
            context_str = f"\n\nContexto del diagrama actual: {json.dumps(request.contexto, ensure_ascii=False, default=str)}"

        response = groq_client.chat.completions.create(
            model=GROQ_MODEL,
            messages=[
                {"role": "system", "content": ASSISTANT_SYSTEM_PROMPT + context_str},
                {"role": "user", "content": request.instruccion},
            ],
            temperature=0.1,
            response_format={"type": "json_object"},
            max_tokens=1024,
        )

        content = response.choices[0].message.content
        parsed = json.loads(content)

        return AiActionResponse(
            explicacion=parsed.get("explicacion", "Procesado correctamente."),
            acciones=[AiAction(**a) for a in parsed.get("acciones", [])],
        )

    except json.JSONDecodeError as e:
        return AiActionResponse(
            explicacion=f"Error al parsear la respuesta del LLM: {str(e)}",
            acciones=[AiAction(tipo="NOT_SUPPORTED", params={"razon": "Respuesta del LLM no fue JSON válido."})],
        )
    except Exception as e:
        return AiActionResponse(
            explicacion=f"Error al procesar con Groq: {str(e)}",
            acciones=[AiAction(tipo="NOT_SUPPORTED", params={"razon": str(e)})],
        )

@router.post("/forms/assign-workflow")
async def ai_assign_workflow(req: AiAssignRequest):
    """
    Analiza un prompt del usuario y selecciona la política de negocio más adecuada.
    """
    if not groq_client:
        raise HTTPException(status_code=400, detail="Groq no configurado.")
    
    system_prompt = f"""Eres un asistente de Inteligencia Artificial para una empresa.
Tu trabajo es escuchar/leer el problema o solicitud de un cliente y asignarle el trámite correcto.

Lista de trámites (flujos de trabajo) disponibles en la empresa:
{json.dumps(req.available_workflows, ensure_ascii=False, indent=2)}

Reglas críticas:
1. Analiza el 'prompt' del cliente.
2. Compara su necesidad con las descripciones y nombres de los trámites disponibles.
3. Si existe un trámite que resuelve su problema, devuelve su 'id' exacto.
4. Si el cliente pide algo que la empresa NO hace (ej. pedir una pizza a una compañía eléctrica), debes rechazarlo. No asignes trámites al azar.
5. Devuelve ÚNICAMENTE un JSON con esta estructura:
   {{
     "assigned_politica_id": "string o null",
     "reason": "Un mensaje breve y amable explicando tu decisión al cliente."
   }}
6. Si decides que ningún trámite aplica, assigned_politica_id debe ser null.
"""

    try:
        response = groq_client.chat.completions.create(
            model=GROQ_MODEL,
            messages=[
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": f"Solicitud del cliente: \"{req.prompt}\""},
            ],
            temperature=0.0,
            response_format={"type": "json_object"}
        )
        
        return json.loads(response.choices[0].message.content)
    except Exception as e:
        import logging
        logging.error("Error en assign-workflow: %s", str(e))
        raise HTTPException(status_code=500, detail="Error en el análisis de asignación de IA.")
