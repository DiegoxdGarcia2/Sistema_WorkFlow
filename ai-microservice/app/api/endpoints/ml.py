import json
import asyncio
import io
from fastapi import APIRouter, HTTPException, Response
from fastapi.responses import StreamingResponse
from typing import Optional, List
from app.core.config import groq_client, GROQ_MODEL
import app.core.config as config
from app.schemas import (
    AnalysisRequest,
    AnalysisResponse,
    InsightsResponse,
    Finding,
    NlToAggregationRequest,
    ExportReportRequest,
    PredictRouteRequest,
    PredictRouteResponse,
)
from ml_service import ejecutar_pipeline_completo, obtener_metricas_flowpulse

router = APIRouter()

@router.get("/flowpulse/summary")
async def get_flowpulse_summary(
    politicaId: Optional[str] = None,
    tenantId: Optional[str] = None,
    slaHorasMeta: float = 24.0,
    cluster: Optional[str] = None,
):
    """
    Retorna el resumen analítico estructurado para el tablero ejecutivo FlowPulse.
    """
    try:
        resultado = await obtener_metricas_flowpulse(
            groq_client,
            politicaId,
            tenantId,
            sla_horas_meta=slaHorasMeta,
            cluster=cluster,
        )
        return resultado
    except Exception as e:
        import logging
        logging.error("Error obteniendo resumen FlowPulse: %s", str(e))
        raise HTTPException(status_code=500, detail=str(e))

# Helper para reporte dinámico (Date String)
def DateNowStr() -> str:
    from datetime import datetime
    return datetime.utcnow().strftime("%Y%m%d%H%M%S")

# Excel Generator helper
def generate_excel_report(data: list, title: str) -> io.BytesIO:
    import pandas as pd
    df = pd.DataFrame(data)
    output = io.BytesIO()
    with pd.ExcelWriter(output, engine='openpyxl') as writer:
        df.to_excel(writer, index=False, sheet_name='Resultados')
        workbook = writer.book
        worksheet = writer.sheets['Resultados']
        # Auto-ajustar columnas
        for col in worksheet.columns:
            max_len = max(len(str(cell.value or '')) for cell in col)
            col_letter = col[0].column_letter
            worksheet.column_dimensions[col_letter].width = max(max_len + 3, 10)
    output.seek(0)
    return output

# Docx Generator helper
def generate_docx_report(data: list, title: str, query: str, tenant_id: str, politica_id: str, chart_image: str = None) -> io.BytesIO:
    from datetime import datetime
    from docx import Document
    from docx.shared import Pt, RGBColor
    from docx.enum.text import WD_ALIGN_PARAGRAPH
    
    doc = Document()
    
    t = doc.add_paragraph()
    run = t.add_run("BPM INTELIGENTE - REPORTE DE ANALÍTICA NLP")
    run.font.name = 'Arial'
    run.font.size = Pt(18)
    run.bold = True
    run.font.color.rgb = RGBColor(79, 70, 229) # Indigo
    t.alignment = WD_ALIGN_PARAGRAPH.CENTER
    
    doc.add_paragraph(f"Generado el: {datetime.utcnow().strftime('%Y-%m-%d %H:%M:%S UTC')}")
    if query:
        doc.add_paragraph(f"Consulta NLP: {query}")
    if politica_id:
        doc.add_paragraph(f"Filtrado por Política ID: {politica_id}")

    if chart_image and chart_image.startswith("data:image"):
        try:
            import base64
            img_data = base64.b64decode(chart_image.split(",")[1])
            img_io = io.BytesIO(img_data)
            doc.add_heading("Visualización de Datos", level=2)
            doc.add_picture(img_io, width=Pt(400))
        except Exception as e:
            print("Error rendering chartImage for DOCX:", e)
        
    doc.add_heading("Datos Generados", level=2)
    
    if not data:
        doc.add_paragraph("No se encontraron registros.")
    else:
        keys = list(data[0].keys())
        table = doc.add_table(rows=1, cols=len(keys))
        table.style = 'Light Shading Accent 1'
        
        hdr_cells = table.rows[0].cells
        for idx, key in enumerate(keys):
            header_text = "Categoría / Agrupación" if key == "_id" else str(key).capitalize()
            hdr_cells[idx].text = header_text
            hdr_cells[idx].paragraphs[0].runs[0].bold = True
            
        for row in data:
            row_cells = table.add_row().cells
            for idx, key in enumerate(keys):
                val = row.get(key, '')
                if val is None:
                    row_cells[idx].text = '-'
                elif isinstance(val, dict) or isinstance(val, list):
                    row_cells[idx].text = json.dumps(val, ensure_ascii=False)
                else:
                    row_cells[idx].text = str(val)
                    
    output = io.BytesIO()
    doc.save(output)
    output.seek(0)
    return output

# PDF Generator helper
def generate_pdf_report(data: list, title: str, query: str, tenant_id: str, politica_id: str, chart_image: str = None) -> io.BytesIO:
    from datetime import datetime
    from reportlab.lib.pagesizes import letter
    from reportlab.lib import colors
    from reportlab.platypus import SimpleDocTemplate, Paragraph, Spacer, Table, TableStyle
    from reportlab.lib.styles import getSampleStyleSheet, ParagraphStyle
    
    output = io.BytesIO()
    doc = SimpleDocTemplate(output, pagesize=letter, rightMargin=36, leftMargin=36, topMargin=36, bottomMargin=36)
    story = []
    
    styles = getSampleStyleSheet()
    
    title_style = ParagraphStyle(
        'DocTitle',
        parent=styles['Normal'],
        fontName='Helvetica-Bold',
        fontSize=18,
        textColor=colors.HexColor('#4f46e5'),
        alignment=1,
        spaceAfter=15
    )
    
    meta_style = ParagraphStyle(
        'DocMeta',
        parent=styles['Normal'],
        fontName='Helvetica',
        fontSize=9,
        textColor=colors.HexColor('#475569'),
        spaceAfter=5
    )
    
    header_style = ParagraphStyle(
        'TableHeader',
        parent=styles['Normal'],
        fontName='Helvetica-Bold',
        fontSize=8,
        textColor=colors.white
    )
    
    cell_style = ParagraphStyle(
        'TableCell',
        parent=styles['Normal'],
        fontName='Helvetica',
        fontSize=7,
        textColor=colors.HexColor('#0f172a')
    )
    
    story.append(Paragraph("BPM INTELIGENTE - REPORTE DE ANALÍTICA NLP", title_style))
    story.append(Paragraph(f"<b>Generado el:</b> {datetime.utcnow().strftime('%Y-%m-%d %H:%M:%S UTC')}", meta_style))
    if query:
        story.append(Paragraph(f"<b>Consulta NLP:</b> {query}", meta_style))
    if politica_id:
        story.append(Paragraph(f"<b>Política de Negocio:</b> {politica_id}", meta_style))
    story.append(Spacer(1, 15))

    if chart_image and chart_image.startswith("data:image"):
        try:
            import base64
            from reportlab.platypus import Image as RLImage
            img_data = base64.b64decode(chart_image.split(",")[1])
            img_io = io.BytesIO(img_data)
            img = RLImage(img_io, width=400, height=250)
            img.hAlign = 'CENTER'
            story.append(img)
            story.append(Spacer(1, 15))
        except Exception as e:
            print("Error parsing chartImage for PDF:", e)
    
    if not data:
        story.append(Paragraph("No se encontraron registros.", cell_style))
    else:
        keys = list(data[0].keys())
        table_data = []
        
        hdr_row = []
        for k in keys:
            header_text = "Categoría / Agrupación" if k == "_id" else str(k).capitalize()
            hdr_row.append(Paragraph(header_text, header_style))
        table_data.append(hdr_row)
        
        for row in data:
            row_row = []
            for k in keys:
                val = row.get(k, '')
                if val is None:
                    txt = '-'
                elif isinstance(val, dict) or isinstance(val, list):
                    txt = json.dumps(val, ensure_ascii=False)
                else:
                    txt = str(val)
                row_row.append(Paragraph(txt, cell_style))
            table_data.append(row_row)
            
        t = Table(table_data, repeatRows=1)
        t.setStyle(TableStyle([
            ('BACKGROUND', (0,0), (-1,0), colors.HexColor('#4f46e5')),
            ('ALIGN', (0,0), (-1,-1), 'LEFT'),
            ('VALIGN', (0,0), (-1,-1), 'TOP'),
            ('INNERGRID', (0,0), (-1,-1), 0.5, colors.HexColor('#cbd5e1')),
            ('BOX', (0,0), (-1,-1), 1, colors.HexColor('#4f46e5')),
            ('TOPPADDING', (0,0), (-1,-1), 5),
            ('BOTTOMPADDING', (0,0), (-1,-1), 5),
            ('ROWBACKGROUNDS', (0,1), (-1,-1), [colors.white, colors.HexColor('#f8fafc')])
        ]))
        story.append(t)
        
    doc.build(story)
    output.seek(0)
    return output


@router.post("/analyze-bottlenecks", response_model=AnalysisResponse)
async def analyze_bottlenecks(request: AnalysisRequest):
    """
    Endpoint legacy adaptado a Fase 3.
    Llama internamente a ml_service y transforma la salida al formato antiguo
    para mantener compatibilidad con Java.
    """
    try:
        resultados = await ejecutar_pipeline_completo(groq_client, request.politicaId, request.tenantId)
        
        findings = []
        for cuello in resultados.get("cuellosBottella", []):
            findings.append(Finding(
                type="BOTTLENECK_REAL",
                nodeId=cuello["actividadId"],
                severity=cuello["severity"],
                message=f"Cuello de botella: Actividad '{cuello['actividadNombre']}' toma {cuello['promedioMinutos']} min (Desviación: {cuello['desviacionSobre']}x).",
                suggestion="Considera dividir esta tarea, asignar más personal, o automatizar pasos repetitivos."
            ))
            
        if not findings:
            findings.append(Finding(
                type="INFO", severity="INFO", nodeId="",
                message="El proceso opera dentro de parámetros normales.",
                suggestion="Continúe monitoreando."
            ))
            
        return AnalysisResponse(findings=findings)
        
    except Exception as e:
        import logging
        logging.error("Error en analyze_bottlenecks: %s", str(e))
        return AnalysisResponse(
            findings=[
                Finding(
                    type="ERROR", severity="CRITICAL", nodeId="",
                    message=f"Error en motor ML: {str(e)}",
                    suggestion="Revise los logs del microservicio."
                )
            ]
        )

@router.get("/insights", response_model=InsightsResponse)
@router.post("/insights", response_model=InsightsResponse)
async def get_insights(politicaId: Optional[str] = None, tenantId: Optional[str] = None):
    """
    Nuevo endpoint de Insights (Fase 3).
    Acepta GET (query param) o POST.
    """
    try:
        resultado = await ejecutar_pipeline_completo(groq_client, politicaId, tenantId)
        return InsightsResponse(**resultado)
    except Exception as e:
        import logging
        logging.error("Error obteniendo insights: %s", str(e))
        raise HTTPException(status_code=500, detail=str(e))

@router.post("/train")
async def train_tf_models():
    """
    Triggers retraining of TensorFlow models and reloads them in memory.
    """
    try:
        import sys
        import os
        
        # Agregar el directorio de scripts al path si no está
        parent_dir = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
        scripts_dir = os.path.join(parent_dir, "scripts")
        if scripts_dir not in sys.path:
            sys.path.append(scripts_dir)
            
        from train_tf_model import extraer_datos, preparar_features, entrenar_modelos, exportar_artefactos
        
        import logging
        logging.info("🔄 Invocando re-entrenamiento de TensorFlow...")
        df_tramites, df_registros = extraer_datos()
        df_features = preparar_features(df_tramites, df_registros)
        
        model_mo, autoencoder, scaler, le_depto, le_politica, le_actividad, metrics = entrenar_modelos(df_features)
        exportar_artefactos(model_mo, autoencoder, scaler, le_depto, le_politica, le_actividad)
        
        import tensorflow as tf
        import tf2onnx
        import onnx
        import onnxruntime as ort
        
        models_dir = os.path.join(parent_dir, "models")
        routing_onnx_path = os.path.join(models_dir, "routing_multi_output.onnx")
        anomaly_onnx_path = os.path.join(models_dir, "anomaly_autoencoder.onnx")
        
        spec = (tf.TensorSpec((None, 6), tf.float32, name="input_features"),)
        routing_onnx, _ = tf2onnx.convert.from_keras(model_mo, input_signature=spec, opset=13)
        onnx.save(routing_onnx, routing_onnx_path)
        
        anomaly_onnx, _ = tf2onnx.convert.from_keras(autoencoder, input_signature=spec, opset=13)
        onnx.save(anomaly_onnx, anomaly_onnx_path)
        
        sess_opts = ort.SessionOptions()
        sess_opts.intra_op_num_threads = 1
        sess_opts.inter_op_num_threads = 1
        
        config.ort_routing_session = ort.InferenceSession(routing_onnx_path, sess_opts)
        config.ort_anomaly_session = ort.InferenceSession(anomaly_onnx_path, sess_opts)
        
        config.ort_routing_input_name = config.ort_routing_session.get_inputs()[0].name
        config.ort_anomaly_input_name = config.ort_anomaly_session.get_inputs()[0].name
        
        config.tf_preprocessing = {
            "scaler": scaler,
            "le_depto": le_depto,
            "le_politica": le_politica,
            "le_actividad": le_actividad
        }
        
        logging.info("✅ Modelos Keras re-entrenados, convertidos a ONNX y recargados en caliente con éxito.")
        return {
            "status": "success", 
            "message": "Keras models retrained, converted to ONNX, and hot-reloaded successfully.",
            "metrics": metrics
        }
    except Exception as e:
        import logging
        logging.exception("Error en train_tf_models")
        raise HTTPException(status_code=500, detail=f"Error durante re-entrenamiento: {str(e)}")

ALLOWED_ANALYTICS_COLLECTIONS = [
    "tramites",
    "registros_actividad",
    "clientes",
    "departamentos",
    "cargos",
    "usuarios",
    "audit_log",
    "politicas_negocio",
    "proyectos",
]

NLP_SCHEMAS_INFO = """
Colecciones reales disponibles en MongoDB (bpm_inteligente):

1. 'registros_actividad': Historial de ejecución de actividades/tareas. (NOTA: NO tiene campo politicaId; se relaciona con 'tramites' vía tramiteId).
   - _id: string
   - tramiteId: string (referencia a tramites._id)
   - actividadId: string
   - actividadNombre: string (nombre legible de la actividad)
   - departamentoId: string (referencia a departamentos._id; usar $lookup para obtener departamentos.nombre)
   - tenantId: string
   - estado: string ("HECHO", "EN_PROGRESO", "PENDIENTE", "CANCELADO")
   - ejecutadoPor: string (nombre completo del funcionario)
   - ejecutadoPorId: string (referencia a usuarios._id)
   - asignadoEn: Date
   - completadoEn: Date (null si aún no finaliza)

2. 'tramites': Instancias de procesos/trámites.
   - _id: string
   - politicaId: string (referencia a politicas_negocio._id; usar $lookup para obtener politicas_negocio.nombre)
   - tenantId: string
   - estado: string ("COMPLETADO", "EN_PROGRESO", "INICIADO", "CANCELADO")
   - iniciadoEn: Date
   - finalizadoEn: Date (null si no está completado)
   - codigoSeguimiento: string
   - clienteId: string
   - documentoCliente: string
   - clienteNombre: string

3. 'clientes': Base de clientes (NO tiene politicaId).
   - _id: string, tenantId: string, nombre: string, apellido: string, ci: string, correo: string, telefono: string, direccion: string, creadoEn: Date

4. 'departamentos': Departamentos organizacionales (NO tiene politicaId).
   - _id: string, tenantId: string, nombre: string, codigo: string, ubicacion: string, presupuesto: number

5. 'cargos': Escala salarial y cargos (NO tiene politicaId).
   - _id: ObjectId, tenantId: string, nombre: string, codigo: string, salarioBase: number, nivel: string

6. 'usuarios': Personal y clientes registrados (NO tiene politicaId).
   - _id: string, tenantId: string, nombre: string, apellido: string, email: string, rol: string ("ADMINISTRADOR", "DISENADOR", "FUNCIONARIO", "CLIENTE"), cargo: string, departamento: string, departamentoId: string, activo: boolean

7. 'politicas_negocio': Definiciones de flujos/procesos.
   - _id: string/ObjectId, tenantId: string, proyectoId: string, nombre: string, version: number, estaActiva: boolean

8. 'audit_log': Bitácora de auditoría del sistema (NO tiene politicaId).
   - _id: string, tenantId: string, usuarioId: string, usuarioNombre: string, accion: string, entidad: string, detalle: string, timestamp: Date

9. 'proyectos': Proyectos que agrupan procesos (NO tiene politicaId).
   - _id: string, tenantId: string, nombre: string, responsable: string, estado: string
"""


def _validate_and_scope_pipeline(
    db,
    collection_name: str,
    pipeline: list,
    tenant_id: Optional[str],
    politica_id: Optional[str],
) -> list:
    """Validates collection allowlist, blocks destructive Mongo operators, and injects strict tenant/process isolation."""
    if collection_name not in ALLOWED_ANALYTICS_COLLECTIONS:
        raise HTTPException(
            status_code=400,
            detail=f"Colección no permitida: {collection_name}. Las permitidas son: {ALLOWED_ANALYTICS_COLLECTIONS}",
        )

    pipeline_str = json.dumps(pipeline).lower()
    destructive_ops = ["$out", "$merge", "$write", "$eval", "$runcommand", "$accumulator", "$function"]
    for op in destructive_ops:
        if op in pipeline_str:
            raise HTTPException(
                status_code=400,
                detail=f"Operador no permitido detectado en la agregación: {op}",
            )

    scoped_pipeline = []
    stage_order = {
        "$match": 0, "$addFields": 1, "$set": 1, "$lookup": 2,
        "$unwind": 3, "$group": 4, "$project": 5, "$sort": 6, "$limit": 7,
    }
    for stage in pipeline:
        if not isinstance(stage, dict) or not stage:
            continue
        if len(stage) > 1:
            for k in sorted(stage.keys(), key=lambda key: stage_order.get(key, 99)):
                scoped_pipeline.append({k: _sanitize_aggregation_node(stage[k])})
        else:
            scoped_pipeline.append({k: _sanitize_aggregation_node(v) for k, v in stage.items()})
    if tenant_id or politica_id:
        tenant_match: dict = {}
        if tenant_id:
            tenant_match["tenantId"] = tenant_id

        if politica_id:
            from bson import ObjectId
            pol_val = {"$in": [politica_id, ObjectId(politica_id)]} if ObjectId.is_valid(politica_id) else politica_id
            if collection_name == "tramites":
                tenant_match["politicaId"] = pol_val
            elif collection_name == "registros_actividad":
                # registros_actividad no tiene politicaId; resolver tramiteIds reales de esa política
                t_query = {"politicaId": pol_val}
                if tenant_id:
                    t_query["tenantId"] = tenant_id
                matched_tids = [str(t["_id"]) for t in db["tramites"].find(t_query, {"_id": 1})]
                tenant_match["tramiteId"] = {"$in": matched_tids}

        if tenant_match:
            has_match = False
            for stage in scoped_pipeline:
                if isinstance(stage, dict) and "$match" in stage and isinstance(stage["$match"], dict):
                    stage["$match"].update(tenant_match)
                    has_match = True
                    break
            if not has_match:
                scoped_pipeline.insert(0, {"$match": tenant_match})

    return scoped_pipeline


def _serialize_mongo_docs(data):
    """Recursively converts MongoDB datetimes and ObjectIds into JSON-serializable values."""
    if isinstance(data, list):
        return [_serialize_mongo_docs(item) for item in data]
    if isinstance(data, dict):
        return {k: _serialize_mongo_docs(v) for k, v in data.items()}
    if hasattr(data, "isoformat"):
        return data.isoformat()
    if data.__class__.__name__ == "ObjectId":
        return str(data)
    return data


def _sanitize_aggregation_node(node):
    """Repara errores sintácticos frecuentes de LLM en expresiones de MongoDB ($cond / $expr)."""
    if isinstance(node, list):
        return [_sanitize_aggregation_node(item) for item in node]
    if isinstance(node, dict):
        if "$cond" in node and isinstance(node["$cond"], list) and len(node["$cond"]) == 1 and isinstance(node["$cond"][0], dict):
            inner = dict(node["$cond"][0])
            if "then" in inner and "else" in inner:
                then_v = _sanitize_aggregation_node(inner.pop("then"))
                else_v = _sanitize_aggregation_node(inner.pop("else"))
                if_v = _sanitize_aggregation_node(inner.pop("if") if "if" in inner else inner)
                return {"$cond": {"if": if_v, "then": then_v, "else": else_v}}
        # Si un bloque tiene tanto $and/$ne como $expr hermanos dentro de una expresión agregada, combinarlos
        if "$expr" in node and len(node) > 1 and any(k.startswith("$") and k != "$expr" for k in node):
            other_parts = {k: v for k, v in node.items() if k != "$expr"}
            expr_part = node["$expr"]
            return {"$and": [_sanitize_aggregation_node(other_parts), _sanitize_aggregation_node(expr_part)]}
        return {k: _sanitize_aggregation_node(v) for k, v in node.items()}
    return node


def _parse_llm_aggregation_plan(raw_content: str) -> tuple[Optional[str], list]:
    """Extrae collection y pipeline de la respuesta JSON del LLM tolerando variantes de clave o fences."""
    cleaned = (raw_content or "").strip()
    if cleaned.startswith("```"):
        cleaned = cleaned.strip("`")
        if cleaned.lower().startswith("json"):
            cleaned = cleaned[4:].strip()
    data = json.loads(cleaned)
    if not isinstance(data, dict):
        return None, []
    collection_name = (
        data.get("collection")
        or data.get("coleccion")
        or data.get("collectionName")
    )
    if isinstance(collection_name, str):
        collection_name = collection_name.strip()
    pipeline = data.get("pipeline") or []
    if not isinstance(pipeline, list):
        pipeline = []
    pipeline = _sanitize_aggregation_node(pipeline)
    return collection_name, pipeline


def _build_nlp_system_prompt() -> str:
    return f"""Eres un Ingeniero de Datos y experto en MongoDB de alta precisión.
Tu tarea es traducir una consulta en lenguaje natural del usuario a un Aggregation Pipeline válido de MongoDB.

Contexto del esquema real de la Base de Datos:
{NLP_SCHEMAS_INFO}

Reglas críticas de generación:
1. Selecciona la colección principal exacta de la lista permitida ({", ".join(ALLOWED_ANALYTICS_COLLECTIONS)}).
2. Siempre que la consulta incluya "por <dimensión>" o pida conteos, totales, promedios o sumas, DEBES incluir una etapa `$group` agrupando por esa dimensión y calculando al menos una métrica numérica (`$sum`, `$avg`), seguida de `$sort`. Nunca devuelvas documentos crudos sin `$group` para consultas agregadas.
3. Para calcular duración en horas entre fechas (`finalizadoEn` vs `iniciadoEn` en `tramites`, o `completadoEn` vs `asignadoEn` en `registros_actividad`):
   - En la primera etapa `$match` pon campos top-level: `{{"iniciadoEn": {{"$ne": null}}, "finalizadoEn": {{"$ne": null}}, "$expr": {{"$gte": ["$finalizadoEn", "$iniciadoEn"]}}}}` (o `asignadoEn`/`completadoEn`).
   - Luego calcula la duración en horas en un `$addFields`: `{{"$addFields": {{"duracionHoras": {{"$divide": [{{"$subtract": ["$finalizadoEn", "$iniciadoEn"]}}, 3600000]}}}}}}` (NO metas `$expr` ni claves mixtas dentro de `$cond`).
   - Luego haz `$group` con `$avg: "$duracionHoras"` y al final `$project` con `{{"$round": ["$horasPromedio", 2]}}`.
4. Cuando agrupes por `departamentoId` o `politicaId`, usa `$lookup` hacia `departamentos` o `politicas_negocio` + `$unwind` (con `preserveNullAndEmptyArrays: true`) para mostrar el campo `nombre` legible en lugar del UUID.
5. Nunca uses operadores de escritura ($out, $merge, $write, $destroy).

Ejemplos exactos válidos:
- Pregunta: "Actividades ejecutadas por funcionario"
  {{"collection": "registros_actividad", "pipeline": [{{"$match": {{"ejecutadoPor": {{"$nin": [null, ""]}}}}}}, {{"$group": {{"_id": "$ejecutadoPor", "actividadesEjecutadas": {{"$sum": 1}}}}}}, {{"$sort": {{"actividadesEjecutadas": -1}}}}, {{"$project": {{"_id": 0, "funcionario": "$_id", "actividadesEjecutadas": 1}}}}]}}
- Pregunta: "Ejecuciones y horas promedio de actividades por departamento"
  {{"collection": "registros_actividad", "pipeline": [{{"$match": {{"asignadoEn": {{"$ne": null}}, "completadoEn": {{"$ne": null}}, "$expr": {{"$gte": ["$completadoEn", "$asignadoEn"]}}}}}}, {{"$addFields": {{"duracionHoras": {{"$divide": [{{"$subtract": ["$completadoEn", "$asignadoEn"]}}, 3600000]}}}}}}, {{"$lookup": {{"from": "departamentos", "localField": "departamentoId", "foreignField": "_id", "as": "depto"}}}}, {{"$unwind": {{"path": "$depto", "preserveNullAndEmptyArrays": true}}}}, {{"$group": {{"_id": {{"$ifNull": ["$depto.nombre", "Sin Departamento"]}}, "ejecuciones": {{"$sum": 1}}, "horasPromedio": {{"$avg": "$duracionHoras"}}}}}}, {{"$project": {{"_id": 0, "departamento": "$_id", "ejecuciones": 1, "horasPromedio": {{"$round": ["$horasPromedio", 2]}}}}}}, {{"$sort": {{"ejecuciones": -1}}}}]}}

6. Responde ESTRICTAMENTE con un objeto JSON válido con las claves exactas "collection" y "pipeline":
{{
  "collection": "nombre_de_la_coleccion",
  "pipeline": [ ... ]
}}
"""


async def _generate_validated_plan(
    db,
    query: str,
    tenant_id: Optional[str],
    politica_id: Optional[str],
    history: Optional[list] = None,
) -> tuple[str, list]:
    """Solicita al LLM el plan JSON de agregación (con 1 reintento si omite colección) y lo valida/aísla."""
    system_prompt = _build_nlp_system_prompt()
    user_content = f"Consulta: \"{query}\"\n"
    if politica_id:
        user_content += f"Filtrar por proceso/política (politicaId): \"{politica_id}\"\n"
    if tenant_id:
        user_content += f"Filtrar por tenantId: \"{tenant_id}\"\n"

    messages = [{"role": "system", "content": system_prompt}]
    if history:
        for msg in history:
            role = "assistant" if msg.role in ("assistant", "system") else "user"
            messages.append({"role": role, "content": msg.content})
    messages.append({"role": "user", "content": user_content})

    last_collection = None
    last_pipeline: list = []
    for attempt in range(2):
        response = groq_client.chat.completions.create(
            model=GROQ_MODEL,
            messages=messages,
            temperature=0.0,
            response_format={"type": "json_object"},
        )
        raw_content = response.choices[0].message.content if response.choices else ""
        collection_name, pipeline = _parse_llm_aggregation_plan(raw_content)
        last_collection, last_pipeline = collection_name, pipeline
        if collection_name in ALLOWED_ANALYTICS_COLLECTIONS and isinstance(pipeline, list):
            scoped = _validate_and_scope_pipeline(
                db, collection_name, pipeline, tenant_id, politica_id
            )
            return collection_name, scoped
        if attempt == 0:
            messages.append({"role": "assistant", "content": raw_content or "{}"})
            messages.append({
                "role": "user",
                "content": f"El JSON anterior omitió una colección válida en 'collection'. Responde SOLO JSON válido con 'collection' perteneciente a {ALLOWED_ANALYTICS_COLLECTIONS} y 'pipeline' como lista.",
            })

    scoped = _validate_and_scope_pipeline(
        db, last_collection, last_pipeline, tenant_id, politica_id
    )
    return last_collection, scoped


@router.post("/nl-to-aggregation")
async def nl_to_aggregation(req: NlToAggregationRequest):
    """
    Traduce una consulta en lenguaje natural a un pipeline de agregación de MongoDB seguro,
    lo ejecuta directamente sobre la base de datos y retorna los resultados formateados.
    """
    if not groq_client:
        raise HTTPException(status_code=400, detail="Proveedor LLM no configurado.")

    from database import get_db
    db = get_db()
    if db is None:
        raise HTTPException(status_code=500, detail="No se pudo conectar a la base de datos.")

    try:
        collection_name, pipeline = await _generate_validated_plan(
            db, req.query, req.tenantId, req.politicaId, req.history
        )

        coll = db[collection_name]

        def execute_aggregation():
            return list(coll.aggregate(pipeline))

        raw_results = await asyncio.to_thread(execute_aggregation)
        serialized_results = _serialize_mongo_docs(raw_results)

        return {
            "collection": collection_name,
            "pipeline": pipeline,
            "results": serialized_results
        }

    except HTTPException:
        raise
    except Exception as e:
        import logging
        logging.exception("Error en nl-to-aggregation")
        raise HTTPException(status_code=500, detail=f"Error en el generador de reportes NLP: {str(e)}")


@router.post("/export-report")
async def export_report(req: ExportReportRequest):
    """
    Ejecuta una consulta NLP o descarga cruda parametrizada y la exporta a PDF, Word o Excel.
    """
    from database import get_db
    db = get_db()
    if db is None:
        raise HTTPException(status_code=500, detail="No se pudo conectar a la base de datos.")

    try:
        collection_name = req.collection
        pipeline = req.pipeline

        if not pipeline and req.query:
            if not groq_client:
                raise HTTPException(status_code=400, detail="Proveedor LLM no configurado.")
            collection_name, pipeline = await _generate_validated_plan(
                db, req.query, req.tenantId, req.politicaId
            )

        if not collection_name or not pipeline:
            raise HTTPException(status_code=400, detail="Colección o consulta inválida.")

        if req.collection and req.pipeline:
            pipeline = _validate_and_scope_pipeline(
                db, collection_name, pipeline, req.tenantId, req.politicaId
            )

        coll = db[collection_name]

        def execute_aggregation():
            return list(coll.aggregate(pipeline))

        raw_results = await asyncio.to_thread(execute_aggregation)

        if not raw_results:
            raise HTTPException(
                status_code=400,
                detail="No se encontraron registros de datos para los criterios seleccionados."
            )

        serialized_results = _serialize_mongo_docs(raw_results)

        cleaned_results = []
        for row in serialized_results:
            if not isinstance(row, dict):
                cleaned_results.append(row)
                continue
            cleaned_row = {}
            for k, v in row.items():
                if k in ["_class", "tenantId", "ejecutadoPorId", "proyectoId", "politicaId"]:
                    continue
                if k == "_id":
                    if isinstance(v, str) and len(v) == 24 and all(c in "0123456789abcdefABCDEF" for c in v):
                        continue
                    if isinstance(v, dict) and "$oid" in v:
                        continue
                cleaned_row[k] = v
            cleaned_results.append(cleaned_row)
        serialized_results = cleaned_results

        fmt = req.format.lower()
        if fmt == "xlsx":
            file_stream = generate_excel_report(serialized_results, f"Reporte de {collection_name}")
            filename = f"reporte-{collection_name}-{DateNowStr()}.xlsx"
            media_type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        elif fmt == "docx":
            file_stream = generate_docx_report(serialized_results, f"Reporte de {collection_name}", req.query, req.tenantId, req.politicaId, req.chartImage)
            filename = f"reporte-{collection_name}-{DateNowStr()}.docx"
            media_type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        elif fmt == "pdf":
            file_stream = generate_pdf_report(serialized_results, f"Reporte de {collection_name}", req.query, req.tenantId, req.politicaId, req.chartImage)
            filename = f"reporte-{collection_name}-{DateNowStr()}.pdf"
            media_type = "application/pdf"
        else:
            raise HTTPException(status_code=400, detail=f"Formato no soportado: {req.format}")

        return StreamingResponse(
            file_stream,
            media_type=media_type,
            headers={
                "Content-Disposition": f"attachment; filename={filename}",
                "Access-Control-Expose-Headers": "Content-Disposition"
            }
        )

    except HTTPException:
        raise
    except Exception as e:
        import logging
        logging.exception("Error en export-report")
        raise HTTPException(status_code=500, detail=f"Error al generar reporte: {str(e)}")

@router.post("/predict-route", response_model=PredictRouteResponse)
async def predict_route(req: PredictRouteRequest):
    if config.ort_routing_session is None or config.ort_anomaly_session is None or config.tf_preprocessing is None:
        raise HTTPException(status_code=503, detail="ONNX models are not loaded.")
        
    try:
        import numpy as np
        import math
        
        def safe_float(val, default=0.0):
            f = float(val)
            if math.isnan(f) or math.isinf(f):
                return default
            return f
        
        scaler = config.tf_preprocessing["scaler"]
        le_depto = config.tf_preprocessing["le_depto"]
        le_politica = config.tf_preprocessing["le_politica"]
        le_actividad = config.tf_preprocessing["le_actividad"]
        
        try:
            depto_idx = le_depto.transform([req.departamento_id])[0]
        except:
            depto_idx = 0
            
        try:
            pol_idx = le_politica.transform([req.politica_id])[0]
        except:
            pol_idx = 0
            
        features = np.array([[
            req.hora_del_dia,
            req.dia_de_semana,
            depto_idx,
            pol_idx,
            req.carga_actual,
            req.historial_cliente
        ]])
        
        features_scaled = scaler.transform(features)
        features_scaled = np.nan_to_num(features_scaled, nan=0.0, posinf=0.0, neginf=0.0)
        
        input_data = features_scaled.astype(np.float32)
        preds = config.ort_routing_session.run(None, {config.ort_routing_input_name: input_data})
        
        duracion_pred = safe_float(preds[0][0][0], 30.0)
        if duracion_pred < 0: duracion_pred = 0.0
            
        prioridad_idx = int(np.argmax(preds[1][0]))
        map_prioridad = {0: "BAJA", 1: "MEDIA", 2: "ALTA"}
        prioridad_str = map_prioridad.get(prioridad_idx, "MEDIA")
        
        ruta_idx = int(np.argmax(preds[2][0]))
        try:
            ruta_str = le_actividad.inverse_transform([ruta_idx])[0]
        except:
            ruta_str = "DEFAULT_NEXT"
            
        reconstruction = config.ort_anomaly_session.run(None, {config.ort_anomaly_input_name: input_data})[0]
        mse = np.mean(np.power(features_scaled - reconstruction, 2), axis=1)
        mse_val = safe_float(mse[0], 0.0)
        is_anomalo = bool(mse_val > 2.5)
        
        score = 1.0 - (duracion_pred / 300.0)
        score = max(0.1, min(0.99, score))
        
        return PredictRouteResponse(
            rutaSugerida=ruta_str,
            tiempoEstimadoMinutos=round(duracion_pred, 1),
            prioridadRecomendada=prioridad_str,
            isAnomalo=is_anomalo,
            scoreEficiencia=round(score, 2)
        )
        
    except Exception as e:
        import logging
        logging.error(f"Error in predict_route: {str(e)}")
        raise HTTPException(status_code=500, detail="Error durante inferencia de ONNX Runtime.")
