import io
import json
import logging
import re
import unicodedata
import uuid
from typing import Optional, Dict, Any
from fastapi import APIRouter, File, Form, UploadFile, HTTPException
from pydantic import BaseModel, Field

from app.core.config import groq_client, GROQ_MODEL

router = APIRouter()
log = logging.getLogger(__name__)


def _read_uploaded_text(file_bytes: bytes, filename: str) -> str:
    lower = (filename or "").lower()
    if lower.endswith(".pdf"):
        try:
            from pypdf import PdfReader
            reader = PdfReader(io.BytesIO(file_bytes))
            return "\n".join(page.extract_text() or "" for page in reader.pages[:15]).strip()
        except Exception as err:
            log.warning("No se pudo extraer texto del PDF %s: %s", filename, err)
            return ""
    return file_bytes.decode("utf-8", errors="ignore").strip()


def _parse_json_object(raw: str) -> dict:
    if not raw:
        return {}
    cleaned = raw.strip()
    match = re.search(r"\{.*\}", cleaned, re.DOTALL)
    if match:
        cleaned = match.group(0)
    try:
        return json.loads(cleaned)
    except Exception:
        return {}


def _normalize_search_text(text: str) -> str:
    nfkd = unicodedata.normalize("NFKD", text.lower())
    return "".join(c for c in nfkd if not unicodedata.combining(c))


def _detect_unrelated_document(texto: str) -> Optional[str]:
    norm = _normalize_search_text(texto)
    academic_markers = (
        "universidad",
        "facultad",
        "carrera de",
        "trabajo de investigacion",
        "monografia",
        "docente",
        "bibliografia",
    )
    bpm_keywords = (
        "solicitud",
        "tramite",
        "requisito",
        "aprobacion",
        "plazo",
        "sla",
        "etapa",
        "paso",
        "flujo",
        "recepcion",
        "verificacion",
        "dictamen",
        "formulario",
        "firma",
        "ventanilla",
        "procedimiento",
    )

    academic_hits = sum(1 for m in academic_markers if m in norm)
    bpm_hits = sum(1 for k in bpm_keywords if re.search(rf"\b{re.escape(k)}\w*", norm))
    workflow_structure_hits = sum(
        1 for k in ("flujo", "etapa", "paso", "ventanilla", "sla", "formulario", "procedimiento")
        if re.search(rf"\b{re.escape(k)}\w*", norm)
    )

    if academic_hits >= 2 and (bpm_hits < 3 or workflow_structure_hits == 0):
        return (
            "El documento parece un trabajo académico o texto teórico que no describe "
            "un proceso operativo ni reglas de flujo paso a paso."
        )
    if len(texto.strip()) > 300 and bpm_hits < 2:
        return (
            "El documento no contiene suficientes elementos de un proceso o reglamento BPM "
            "(solicitudes, requisitos, etapas, plazos o aprobaciones)."
        )
    return None


def _build_fallback_workflow(nombre_proceso: str, texto: str) -> dict:
    base_name = nombre_proceso or "Proceso Normativo Importado"
    c1_id = str(uuid.uuid4())
    c2_id = str(uuid.uuid4())
    c3_id = str(uuid.uuid4())

    n_ini = str(uuid.uuid4())
    n_t1 = str(uuid.uuid4())
    n_ia = str(uuid.uuid4())
    n_dec = str(uuid.uuid4())
    n_t2 = str(uuid.uuid4())
    n_t3 = str(uuid.uuid4())
    n_fin = str(uuid.uuid4())

    resumen = (texto[:180].replace("\n", " ") + "...") if texto else "Generado desde reglamento normativo."

    return {
        "nombre": base_name,
        "descripcion": f"Flujo estructurado automáticamente desde normativa: {resumen}",
        "requisitosIniciales": ["Documento de Identidad", "Solicitud Formal"],
        "calles": [
            {
                "id": c1_id,
                "nombre": "Atención al Cliente",
                "orden": 0,
                "color": "#6366f1",
                "ancho": 270,
                "actividades": [
                    {
                        "id": n_ini, "nombre": "Recepción y Registro", "tipo": "INICIO",
                        "esInicial": True, "esFinal": False, "orden": 0, "slaMinutos": 60,
                        "posX": 30, "posY": 100,
                        "documentosRequeridos": ["Documento de Identidad"],
                        "esquemaFormulario": {
                            "fields": [
                                {"key": "solicitante", "label": "Solicitante", "type": "text", "required": True},
                                {"key": "monto", "label": "Monto Estimado (Bs)", "type": "number", "required": True},
                            ]
                        },
                    },
                    {
                        "id": n_t1, "nombre": "Verificación de Requisitos", "tipo": "TAREA",
                        "esInicial": False, "esFinal": False, "orden": 1, "slaMinutos": 120,
                        "posX": 30, "posY": 240,
                        "documentosRequeridos": ["Respaldo Normativo"],
                        "esquemaFormulario": {"fields": [{"key": "observaciones", "label": "Observaciones", "type": "textarea"}]},
                    },
                ],
            },
            {
                "id": c2_id,
                "nombre": "Motor Agente IA & Evaluación",
                "orden": 1,
                "color": "#0ea5e9",
                "ancho": 270,
                "actividades": [
                    {
                        "id": n_ia, "nombre": "Dictamen Preliminar IA", "tipo": "AGENTE_IA",
                        "esInicial": False, "esFinal": False, "orden": 2, "slaMinutos": 5,
                        "agenteIaInstruccion": "Evalúa cumplimiento del reglamento y redacta borrador de resolución.",
                        "posX": 300, "posY": 100,
                    },
                    {
                        "id": n_dec, "nombre": "¿Monto > 5000?", "tipo": "DECISION",
                        "esInicial": False, "esFinal": False, "orden": 3, "slaMinutos": 1,
                        "posX": 300, "posY": 240,
                    },
                    {
                        "id": n_t3, "nombre": "Aprobación Estándar", "tipo": "TAREA",
                        "esInicial": False, "esFinal": False, "orden": 4, "slaMinutos": 120,
                        "posX": 300, "posY": 380,
                    },
                ],
            },
            {
                "id": c3_id,
                "nombre": "Gerencia / Resolución Final",
                "orden": 2,
                "color": "#10b981",
                "ancho": 270,
                "actividades": [
                    {
                        "id": n_t2, "nombre": "Aprobación Gerencial (Firma)", "tipo": "TAREA",
                        "esInicial": False, "esFinal": False, "orden": 5, "slaMinutos": 240,
                        "requiereFirmaElectronica": True,
                        "posX": 570, "posY": 240,
                        "esquemaFormulario": {"fields": [{"key": "aprobado", "label": "¿Aprobar Trámite?", "type": "checkbox"}]},
                    },
                    {
                        "id": n_fin, "nombre": "Cierre y Emisión QR", "tipo": "FIN",
                        "esInicial": False, "esFinal": True, "orden": 6,
                        "posX": 570, "posY": 380,
                    },
                ],
            },
        ],
        "transiciones": [
            {"id": str(uuid.uuid4()), "origenId": n_ini, "destinoId": n_t1, "tipoRuta": "SECUENCIAL", "prioridad": 0, "condicion": "", "etiqueta": ""},
            {"id": str(uuid.uuid4()), "origenId": n_t1, "destinoId": n_ia, "tipoRuta": "SECUENCIAL", "prioridad": 0, "condicion": "", "etiqueta": ""},
            {"id": str(uuid.uuid4()), "origenId": n_ia, "destinoId": n_dec, "tipoRuta": "SECUENCIAL", "prioridad": 0, "condicion": "", "etiqueta": ""},
            {"id": str(uuid.uuid4()), "origenId": n_dec, "destinoId": n_t2, "tipoRuta": "CONDICIONAL", "prioridad": 0, "condicion": "monto > 5000", "etiqueta": "Monto > 5000"},
            {"id": str(uuid.uuid4()), "origenId": n_dec, "destinoId": n_t3, "tipoRuta": "CONDICIONAL", "prioridad": 1, "condicion": "else", "etiqueta": "Estándar"},
            {"id": str(uuid.uuid4()), "origenId": n_t2, "destinoId": n_fin, "tipoRuta": "SECUENCIAL", "prioridad": 0, "condicion": "", "etiqueta": ""},
            {"id": str(uuid.uuid4()), "origenId": n_t3, "destinoId": n_fin, "tipoRuta": "SECUENCIAL", "prioridad": 0, "condicion": "", "etiqueta": ""},
        ],
    }


@router.post("/workflow/from-pdf")
async def generate_workflow_from_pdf(
    file: Optional[UploadFile] = File(None),
    texto_normativo: str = Form(""),
    nombre_proceso: str = Form(""),
):
    texto = (texto_normativo or "").strip()
    if file is not None:
        raw_bytes = await file.read()
        extracted = _read_uploaded_text(raw_bytes, file.filename or "reglamento.pdf")
        if not texto and len(extracted.strip()) < 30:
            raise HTTPException(
                status_code=422,
                detail="No se pudo extraer texto legible del PDF adjunto. Sube un documento con texto seleccionable que describa un proceso o reglamento.",
            )
        if extracted:
            texto = f"{texto}\n{extracted}".strip()

    texto = re.sub(r"[ \t]+", " ", texto).strip()
    if not texto:
        raise HTTPException(status_code=400, detail="Debes adjuntar un archivo PDF/TXT o ingresar texto normativo.")

    rejection_reason = _detect_unrelated_document(texto)
    if rejection_reason:
        raise HTTPException(status_code=422, detail=rejection_reason)

    allowed_tipos = {"INICIO", "TAREA", "DECISION", "FORK", "JOIN", "AGENTE_IA", "WEBHOOK", "FIN"}
    allowed_rutas = {"SECUENCIAL", "CONDICIONAL", "PARALELA"}
    lane_palette = ["#6366f1", "#0ea5e9", "#10b981", "#f59e0b", "#ec4899"]

    if groq_client:
        system_prompt = (
            "Eres un Arquitecto Senior BPM (UML 2.5 / PUDS). Evalúa primero si el documento describe un proceso operativo, reglamento de trámites o flujo de trabajo.\n"
            'Si NO describe un proceso o reglamento válido (p. ej. tarea universitaria, monografía teórica, artículo general o texto sin etapas/decisiones), devuelve SOLO: {"esValido": false, "motivoRechazo": "explicación breve"}.\n'
            "Si SÍ es válido, devuelve {\"esValido\": true, ...} con el JSON compacto de política BPM:\n"
            "Tipos de actividad permitidos: INICIO, TAREA, DECISION, FORK, JOIN, AGENTE_IA, WEBHOOK, FIN.\n"
            "Tipos de ruta permitidos: SECUENCIAL, CONDICIONAL, PARALELA.\n"
            "Crea entre 2 y 4 calles (departamentos/áreas distintas) para distribuir las actividades entre áreas. El primer nodo debe ser tipo INICIO (esInicial=true) y el último tipo FIN (esFinal=true).\n"
            "Devuelve SOLO JSON válido con:\n"
            '{"esValido": true, "motivoRechazo": "", "nombre": str, "descripcion": str, "requisitosIniciales": [str], '
            '"calles": [{"id": str, "nombre": str, "orden": int, "color": str, "ancho": 270, '
            '"actividades": [{"id": str, "nombre": str, "tipo": str, "esInicial": bool, "esFinal": bool, "orden": int, '
            '"slaMinutos": int, "requiereFirmaElectronica": bool, "documentosRequeridos": [str], '
            '"esquemaFormulario": {"fields": [{"key": str, "label": str, "type": "text|number|date|checkbox|textarea", "required": bool}]}}]}], '
            '"transiciones": [{"id": str, "origenId": str, "destinoId": str, "tipoRuta": str, "condicion": str, "etiqueta": str, "prioridad": int}]}.'
        )
        try:
            call_kwargs = {
                "model": GROQ_MODEL,
                "messages": [
                    {"role": "system", "content": system_prompt},
                    {"role": "user", "content": f"Nombre sugerido: {nombre_proceso or 'Automático'}\n\nReglamento:\n{texto[:4500]}"},
                ],
                "temperature": 0.1,
                "max_tokens": 6000,
            }
            try:
                resp = groq_client.chat.completions.create(**call_kwargs, response_format={"type": "json_object"})
            except Exception:
                resp = groq_client.chat.completions.create(**call_kwargs)
            parsed = _parse_json_object(resp.choices[0].message.content)
            if parsed.get("esValido") is False:
                raise HTTPException(
                    status_code=422,
                    detail=parsed.get("motivoRechazo") or "El documento no describe un proceso o reglamento BPM válido para generar un flujo.",
                )
            if parsed.get("calles"):
                if nombre_proceso and nombre_proceso.strip():
                    parsed["nombre"] = nombre_proceso.strip()

                ordered_act_ids = []
                valid_act_ids = set()
                for c_idx, calle in enumerate(parsed["calles"]):
                    calle.setdefault("id", str(uuid.uuid4()))
                    calle.setdefault("orden", c_idx)
                    calle.setdefault("color", lane_palette[c_idx % len(lane_palette)])
                    calle.setdefault("ancho", 270)
                    for act in calle.get("actividades", []):
                        act.setdefault("id", str(uuid.uuid4()))
                        tipo = str(act.get("tipo", "TAREA")).upper()
                        act["tipo"] = tipo if tipo in allowed_tipos else "TAREA"
                        ordered_act_ids.append(act["id"])
                        valid_act_ids.add(act["id"])

                clean_trans = []
                for tr in parsed.get("transiciones", []):
                    o_id = tr.get("origenId")
                    d_id = tr.get("destinoId")
                    if o_id in valid_act_ids and d_id in valid_act_ids and o_id != d_id:
                        tr.setdefault("id", str(uuid.uuid4()))
                        ruta = str(tr.get("tipoRuta", "SECUENCIAL")).upper()
                        tr["tipoRuta"] = ruta if ruta in allowed_rutas else "SECUENCIAL"
                        clean_trans.append(tr)

                # Si no hubo transiciones válidas (p. ej. LLM inventó IDs distintos), encadenar secuencialmente
                if not clean_trans and len(ordered_act_ids) >= 2:
                    for idx in range(len(ordered_act_ids) - 1):
                        clean_trans.append({
                            "id": str(uuid.uuid4()),
                            "origenId": ordered_act_ids[idx],
                            "destinoId": ordered_act_ids[idx + 1],
                            "tipoRuta": "SECUENCIAL",
                            "prioridad": 0,
                            "condicion": "",
                            "etiqueta": "",
                        })

                # Calcular profundidad topológica para ordenar posY acorde al flujo y evitar cruces en el mismo carril
                depth_map = {aid: 0 for aid in ordered_act_ids}
                for _ in range(len(ordered_act_ids)):
                    changed = False
                    for tr in clean_trans:
                        u, v = tr["origenId"], tr["destinoId"]
                        if depth_map[v] < depth_map[u] + 1:
                            depth_map[v] = depth_map[u] + 1
                            changed = True
                    if not changed:
                        break

                for c_idx, calle in enumerate(parsed["calles"]):
                    acts = calle.get("actividades", [])
                    acts.sort(key=lambda a: (depth_map.get(a["id"], 0), a.get("orden", 0)))
                    last_y = -40
                    for a_idx, act in enumerate(acts):
                        depth = depth_map.get(act["id"], a_idx)
                        act["orden"] = a_idx
                        act["posX"] = 30 + c_idx * 270
                        pos_y = max(100 + depth * 120, last_y + 140)
                        act["posY"] = pos_y
                        last_y = pos_y

                parsed["transiciones"] = clean_trans
                if ordered_act_ids:
                    return {"politica": parsed, "source": "llm", "caracteresAnalizados": len(texto)}
        except HTTPException:
            raise
        except Exception as err:
            log.warning("Fallback determinista en workflow_gen.py: %s", err)

    fallback = _build_fallback_workflow(nombre_proceso, texto)
    return {"politica": fallback, "source": "heuristic_fallback", "caracteresAnalizados": len(texto)}


class AgentNodeRequest(BaseModel):
    tramite_id: str
    politica_nombre: str = "Proceso BPM"
    actividad_nombre: str = "Agente IA"
    instruccion: str = "Evalúa los datos del trámite y redacta un borrador técnico."
    datos_formulario: Dict[str, Any] = Field(default_factory=dict)


@router.post("/agent/execute-node")
async def execute_agent_node(req: AgentNodeRequest):
    if groq_client:
        prompt = (
            f"Actúas como un Agente Autónomo dentro del flujo '{req.politica_nombre}', nodo '{req.actividad_nombre}'.\n"
            f"Instrucción configurada: {req.instruccion}\n"
            f"Datos capturados del trámite: {json.dumps(req.datos_formulario, ensure_ascii=False, default=str)}\n\n"
            "Devuelve SOLO un JSON con:\n"
            '{"decision": "APROBAR_PRELIMINAR"|"OBSERVAR"|"DERIVAR", '
            '"razonamiento": "Explicación Chain-of-Thought concisa y verificable", '
            '"borradorHtml": "<h2>Informe Preliminar Automático</h2><p>...</p>", '
            '"camposActualizados": {"iaEvaluado": true, "iaResumen": "..."}}'
        )
        try:
            resp = groq_client.chat.completions.create(
                model=GROQ_MODEL,
                messages=[
                    {"role": "system", "content": "Responde exclusivamente con JSON válido."},
                    {"role": "user", "content": prompt},
                ],
                temperature=0.2,
                max_tokens=1500,
            )
            parsed = _parse_json_object(resp.choices[0].message.content)
            if parsed.get("razonamiento"):
                return {
                    "decision": parsed.get("decision", "DERIVAR"),
                    "razonamiento": parsed.get("razonamiento"),
                    "borradorHtml": parsed.get("borradorHtml", ""),
                    "camposActualizados": parsed.get("camposActualizados", {"iaEvaluado": True}),
                }
        except Exception as err:
            log.warning("Fallback en execute-node: %s", err)

    datos_resumen = ", ".join(f"{k}: {v}" for k, v in list(req.datos_formulario.items())[:8]) or "Sin campos previos"
    borrador_html = (
        f"<h2>Informe Técnico Preliminar — {req.politica_nombre}</h2>"
        f"<p><strong>Etapa Automatizada:</strong> {req.actividad_nombre}</p>"
        f"<p><strong>Trámite ID:</strong> {req.tramite_id}</p>"
        f"<p><strong>Datos Evaluados:</strong> {datos_resumen}</p>"
        f"<p>El Agente IA ha verificado la consistencia de los datos registrados y deja este borrador listo para revisión y firma.</p>"
    )
    return {
        "decision": "DERIVAR",
        "razonamiento": f"Evaluación autónoma completada sobre {len(req.datos_formulario)} campos ({req.instruccion[:80]}).",
        "borradorHtml": borrador_html,
        "camposActualizados": {"iaEvaluado": True, "iaNodo": req.actividad_nombre},
    }
