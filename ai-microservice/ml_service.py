"""
ml_service.py — Motor de Análisis de Machine Learning y Generación de Insights

ARQUITECTURA (Fase 3):
1. Pandas: Detección de cuellos de botella calculando medias y desviaciones estándar
   directamente de los datos históricos en MongoDB.
2. Scikit-learn: Entrenamiento de un RandomForestRegressor para estimar la duración
   de nuevos trámites basado en el historial.
3. Groq (LLM): Traducción de las métricas numéricas a insights y recomendaciones
   naturales y procesables para negocio.
"""

import logging
import json
from collections import defaultdict
from datetime import datetime
from typing import Optional, Any, Dict, List, Tuple
from bson import ObjectId
import pandas as pd
from sklearn.ensemble import RandomForestRegressor
from sklearn.preprocessing import LabelEncoder
from sklearn.metrics import r2_score

from database import get_collection
from app.core.config import GROQ_MODEL
# Importamos el cliente LLM desde main.py / endpoints para reutilizarlo.

log = logging.getLogger(__name__)

# System prompt para generar los insights de ML
INSIGHTS_SYSTEM_PROMPT = """Eres un Analista de Negocio Senior y Data Scientist experto en BPM (Business Process Management).
Recibirás un JSON con datos analíticos de ejecución de procesos, incluyendo métricas globales, cuellos de botella detectados estadísticamente y predicciones de un modelo de Machine Learning.

Tu objetivo es interpretar estos datos numéricos y redactar un reporte ejecutivo:
1. Identifica los principales problemas usando los NOMBRES CONCRETOS de las actividades.
2. Cuantifica el impacto de forma clara (ej: "La tarea X es 2.5 veces más lenta que el promedio").
3. Proporciona recomendaciones accionables y específicas para optimizar el flujo.
4. Explica brevemente la predicción del modelo (ej: "Basado en el historial, los próximos trámites tomarán X días...").
5. Redacta el resultado en 3 a 5 párrafos, en español, con tono profesional y directo.

IMPORTANTE:
- NO repitas simplemente los números, dales contexto de negocio.
- Usa formato Markdown ligero (negritas para métricas clave o nombres de tareas).
- Si la 'confianza' de la predicción es 0.0, aclara que faltan datos históricos para hacer una estimación precisa y sugiere ejecutar más trámites.
"""

def cargar_datos(politica_id: Optional[str] = None, tenant_id: Optional[str] = None) -> pd.DataFrame:
    """
    Carga los registros de actividades desde MongoDB y los convierte en un DataFrame de Pandas.
    Filtra por registros completados y calcula la duración en minutos.
    """
    coll = get_collection("registros_actividad")
    if coll is None:
        return pd.DataFrame()
        
    query = {"estado": "HECHO", "asignadoEn": {"$ne": None}, "completadoEn": {"$ne": None}}
    if tenant_id:
        query["tenantId"] = tenant_id

    if politica_id:
        # Resolver trámites asociados a la política
        tramites_coll = get_collection("tramites")
        if tramites_coll is not None:
            tramite_query = {"politicaId": politica_id}
            if tenant_id:
                tramite_query["tenantId"] = tenant_id
            cursor_tramites = tramites_coll.find(tramite_query, {"_id": 1})
            tramite_ids = [str(t["_id"]) for t in cursor_tramites]
            query["tramiteId"] = {"$in": tramite_ids}
        else:
            query["tramiteId"] = {"$in": []}

        
    # Usar projection para traer solo lo necesario
    cursor = coll.find(
        query, 
        {"actividadId": 1, "actividadNombre": 1, "departamentoId": 1, "asignadoEn": 1, "completadoEn": 1, "tramiteId": 1}
    )
    
    data = list(cursor)
    if not data:
        return pd.DataFrame()
        
    df = pd.DataFrame(data)
    
    # Asegurar que las columnas esperadas existan para evitar KeyErrors en pandas
    if 'actividadNombre' not in df.columns:
        df['actividadNombre'] = df['actividadId'] if 'actividadId' in df.columns else None
    if 'departamentoId' not in df.columns:
        df['departamentoId'] = 'UNKNOWN'
    if 'tramiteId' not in df.columns:
        df['tramiteId'] = None
        
    # Asegurar tipos datetime
    df['asignadoEn'] = pd.to_datetime(df['asignadoEn'])
    df['completadoEn'] = pd.to_datetime(df['completadoEn'])
    
    # Calcular duración en minutos
    df['duracion_minutos'] = (df['completadoEn'] - df['asignadoEn']).dt.total_seconds() / 60.0
    
    # Limpiar duraciones negativas (por posibles errores de reloj)
    df.loc[df['duracion_minutos'] < 0, 'duracion_minutos'] = 0.0
    
    return df

def detectar_cuellos_botella(df: pd.DataFrame) -> tuple[Dict[str, Any], List[Dict[str, Any]]]:
    """
    Analiza el DataFrame para encontrar cuellos de botella.
    Retorna (Métricas globales, Lista de cuellos de botella).
    """
    if df.empty:
        return {"totalRegistros": 0, "duracionPromedioMinutos": 0.0, "desviacionEstandar": 0.0, "tasaCompletitud": 0.0}, []
        
    total_registros = len(df)
    promedio_global = df['duracion_minutos'].mean()
    if pd.isna(promedio_global):
        promedio_global = 0.0
    else:
        promedio_global = float(promedio_global)

    std_global = df['duracion_minutos'].std() if total_registros > 1 else 0.0
    if pd.isna(std_global):
        std_global = 0.0
    else:
        std_global = float(std_global)
    
    metricas = {
        "totalRegistros": total_registros,
        "duracionPromedioMinutos": round(promedio_global, 2),
        "desviacionEstandar": round(std_global, 2),
        "tasaCompletitud": 1.0 # Simplificado por ahora
    }
    
    # Agrupar por actividad
    stats_actividad = df.groupby('actividadId').agg(
        nombre=('actividadNombre', 'first'),
        promedio=('duracion_minutos', 'mean'),
        count=('duracion_minutos', 'count')
    ).reset_index()
    
    # Nombre por defecto si no viene en DB
    stats_actividad['nombre'] = stats_actividad['nombre'].fillna(stats_actividad['actividadId'])
    
    cuellos_botella = []
    
    for _, row in stats_actividad.iterrows():
        # Regla: Toma más que el promedio global + 0.5 desviaciones (umbral más sensible) o es más del 150% del promedio
        # Y tiene al menos 2 ocurrencias para evitar falsos positivos por un caso aislado
        if (row['promedio'] > promedio_global * 1.5 or (std_global > 0 and row['promedio'] > promedio_global + 0.5 * std_global)) and row['count'] >= 2:
            
            desviacion_sobre = row['promedio'] / promedio_global if promedio_global > 0 else 1.0
            
            severity = "WARNING"
            if desviacion_sobre > 2.0:
                severity = "CRITICAL"
                
            promedio_minutos = float(row['promedio'])
            desviacion_sobre_val = float(desviacion_sobre)
            if pd.isna(promedio_minutos): promedio_minutos = 0.0
            if pd.isna(desviacion_sobre_val): desviacion_sobre_val = 1.0

            cuellos_botella.append({
                "actividadId": str(row['actividadId']),
                "actividadNombre": str(row['nombre']),
                "promedioMinutos": round(promedio_minutos, 2),
                "desviacionSobre": round(desviacion_sobre_val, 1),
                "severity": severity,
                "numEjecuciones": int(row['count'])
            })
            
    # Ordenar por severidad y luego por desviación (de peor a mejor)
    cuellos_botella.sort(key=lambda x: (x['severity'] == 'CRITICAL', x['desviacionSobre']), reverse=True)
    
    return metricas, cuellos_botella

def entrenar_predictor(df: pd.DataFrame) -> Dict[str, Any]:
    """
    Entrena un RandomForest simple para predecir la duración del trámite.
    Retorna métricas del modelo y la predicción estimada.
    """
    placeholder = {
        "duracionEstimadaDias": 0.0,
        "confianza": 0.0,
        "factoresRelevantes": []
    }
    try:
        if df.empty or 'tramiteId' not in df.columns:
            return placeholder
            
        # Necesitamos agrupar a nivel de trámite para predecir cuánto tarda un trámite completo
        # Eliminamos registros sin tramiteId
        df_tramites = df.dropna(subset=['tramiteId']).copy()
        
        if df_tramites.empty:
            return placeholder
            
        # Extraer features por trámite
        # 1. Total de duración (Target)
        # 2. Conteo de tareas (Feature)
        # 3. Departamento más frecuente (Feature categórica)
        # 4. Hora del día de inicio del trámite (Feature)
        
        tramites_stats = df_tramites.groupby('tramiteId').agg(
            duracion_total_min=('duracion_minutos', 'sum'),
            num_tareas=('actividadId', 'count'),
            inicio_tramite=('asignadoEn', 'min')
        ).reset_index()
        
        # Obtener el departamento dominante para cada trámite
        departamentos = df_tramites.groupby('tramiteId')['departamentoId'].agg(lambda x: x.mode()[0] if not x.mode().empty else "UNKNOWN").reset_index()
        tramites_stats = pd.merge(tramites_stats, departamentos, on='tramiteId')
        
        # Extraer feature temporal
        tramites_stats['hora_inicio'] = tramites_stats['inicio_tramite'].dt.hour
        
        # Necesitamos suficientes datos para entrenar (ej. 5 trámites)
        if len(tramites_stats) < 5:
            # Fallback analítico si no hay datos para ML
            mean_dur = tramites_stats['duracion_total_min'].mean()
            dias_promedio = float(mean_dur / (60.0 * 24.0)) if (len(tramites_stats) > 0 and not pd.isna(mean_dur)) else 0.0
            return {
                "duracionEstimadaDias": round(dias_promedio, 2),
                "confianza": 0.0,
                "factoresRelevantes": ["Datos insuficientes para ML. Se usa promedio simple."]
            }
            
        # pyrefly: ignore [missing-import]
        import numpy as np
        # Codificar de forma cíclica la hora de inicio
        tramites_stats['hora_sin'] = np.sin(2 * np.pi * tramites_stats['hora_inicio'] / 24.0)
        tramites_stats['hora_cos'] = np.cos(2 * np.pi * tramites_stats['hora_inicio'] / 24.0)
        
        # Codificar variables categóricas
        le = LabelEncoder()
        # Manejar posibles valores nulos
        tramites_stats['departamentoId'] = tramites_stats['departamentoId'].fillna('UNKNOWN')
        # Convertir a string para LabelEncoder
        tramites_stats['departamentoId'] = tramites_stats['departamentoId'].astype(str)
        tramites_stats['dep_encoded'] = le.fit_transform(tramites_stats['departamentoId'])
        
        X = tramites_stats[['num_tareas', 'dep_encoded', 'hora_sin', 'hora_cos']]
        y = tramites_stats['duracion_total_min']
        
        # Entrenar modelo
        model = RandomForestRegressor(n_estimators=50, random_state=42, max_depth=5)
        model.fit(X, y)
        
        # Evaluar (en el mismo set por simplicidad de este MVP, o R^2)
        y_pred = model.predict(X)
        r2 = r2_score(y, y_pred)
        
        # Evitar confianzas negativas (R2 puede ser negativo si el modelo es peor que predecir la media)
        confianza = float(max(0.0, r2))
        if pd.isna(confianza): confianza = 0.0
        
        # Extraer importancia de features
        importancias = model.feature_importances_
        nombres_features = ['Cantidad de Tareas', 'Departamento Asignado', 'Hora (Seno)', 'Hora (Coseno)']
        
        factores = []
        for i, imp in enumerate(importancias):
            if imp > 0.1: # Solo factores relevantes (>10% importancia)
                factores.append(f"{nombres_features[i]} ({round(float(imp) * 100)}%)")
                
        # Estimar duración para un "trámite promedio"
        X_mean = pd.DataFrame([X.mean().to_dict()])
        duracion_estimada_min = float(model.predict(X_mean)[0])
        if pd.isna(duracion_estimada_min): duracion_estimada_min = 0.0
        duracion_estimada_dias = duracion_estimada_min / (60.0 * 24.0)
        
        return {
            "duracionEstimadaDias": round(duracion_estimada_dias, 2),
            "confianza": round(confianza, 2),
            "factoresRelevantes": factores if factores else ["Ningún factor fuertemente determinante"]
        }
        
    except Exception as e:
        log.error("Error entrenando modelo de ML: %s", str(e))
        return placeholder

async def generar_insights_groq(groq_client, data_json: str) -> str:
    """Pide a Groq que genere insights en lenguaje natural basados en los datos numéricos."""
    if not groq_client:
        return "El motor de inferencia Groq no está configurado. Revisa la variable GROQ_API_KEY."
        
    try:
        response = groq_client.chat.completions.create(
            model=GROQ_MODEL,
            messages=[
                {"role": "system", "content": INSIGHTS_SYSTEM_PROMPT},
                {"role": "user", "content": f"Analiza los siguientes datos de ejecución de procesos y genera insights:\n\n{data_json}"}
            ],
            temperature=0.3,
            max_tokens=1500,
        )
        return response.choices[0].message.content
    except Exception as e:
        log.error("Error generando insights con Groq: %s", str(e))
        return f"No se pudieron generar los insights automáticos debido a un error: {str(e)}"

async def ejecutar_pipeline_completo(groq_client, politica_id: Optional[str] = None, tenant_id: Optional[str] = None) -> Dict[str, Any]:
    """Orquesta todo el pipeline: Pandas -> Scikit-learn -> Groq."""
    
    # 1. Extraer datos directamente de MongoDB
    df = cargar_datos(politica_id, tenant_id)
    
    # Inicializar respuesta por defecto
    respuesta = {
        "politicaId": politica_id,
        "generadoEn": datetime.utcnow().isoformat() + "Z",
        "metricas": {"totalRegistros": 0, "duracionPromedioMinutos": 0.0, "desviacionEstandar": 0.0, "tasaCompletitud": 0.0},
        "cuellosBottella": [],
        "prediccion": {"duracionEstimadaDias": 0.0, "confianza": 0.0, "factoresRelevantes": []},
        "insightsNaturales": "",
        "alertas": []
    }
    
    if df.empty:
        respuesta["insightsNaturales"] = "No hay suficientes datos de ejecución para realizar un análisis. " \
                                       "Complete instancias de este proceso para habilitar el motor de Machine Learning."
        respuesta["alertas"].append({"nivel": "INFO", "mensaje": "Datos insuficientes en MongoDB para este análisis."})
        return respuesta
        
    # 2. Análisis Estadístico (Pandas)
    metricas, cuellos = detectar_cuellos_botella(df)
    respuesta["metricas"] = metricas
    respuesta["cuellosBottella"] = cuellos
    
    # Generar alertas
    for c in cuellos:
        respuesta["alertas"].append({
            "nivel": c["severity"],
            "mensaje": f"Cuello de botella en '{c['actividadNombre']}': toma {c['promedioMinutos']} min (desviación {c['desviacionSobre']}x)"
        })
        
    # 3. Machine Learning (Scikit-learn)
    respuesta["prediccion"] = entrenar_predictor(df)
    
    # 4. Generación de Insights (Groq LLM)
    # Preparamos un JSON resumido para Groq (sin campos técnicos irrelevantes)
    datos_para_llm = json.dumps({
        "metricas_globales": metricas,
        "cuellos_botella_detectados": cuellos,
        "prediccion_ml": respuesta["prediccion"]
    }, ensure_ascii=False)
    
    insights = await generar_insights_groq(groq_client, datos_para_llm)
    respuesta["insightsNaturales"] = insights
    
    return respuesta


COMPLETED_STATES = {"COMPLETADO", "FINALIZADO", "APROBADO"}
ACTIVE_STATES = {"EN_PROGRESO", "INICIADO", "ACTIVO"}
PAUSED_OR_CANCELLED_STATES = {"CANCELADO", "PAUSADO", "DETENIDO", "RECHAZADO"}


def _build_politica_match(politica_id: Optional[str]) -> Optional[Dict[str, Any]]:
    """Builds a MongoDB filter matching a policy ID whether stored as string or ObjectId."""
    if not politica_id or politica_id in ("all", "null", "undefined"):
        return None
    candidates: List[Any] = [politica_id]
    if ObjectId.is_valid(politica_id):
        candidates.append(ObjectId(politica_id))
    return {"$in": candidates} if len(candidates) > 1 else politica_id


def _load_cost_context(tenant_id: Optional[str]) -> Tuple[Dict[str, float], float]:
    """Computes real hourly labor rates (Bs/h, 160h/month) per userId from cargos and usuarios."""
    cargos_coll = get_collection("cargos")
    usuarios_coll = get_collection("usuarios")
    t_filter = {"tenantId": tenant_id} if tenant_id else {}

    cargo_rates: Dict[str, float] = {}
    if cargos_coll is not None:
        for c in cargos_coll.find(t_filter, {"nombre": 1, "salarioBase": 1}):
            salario = c.get("salarioBase")
            if isinstance(salario, (int, float)) and salario > 0 and c.get("nombre"):
                cargo_rates[str(c["nombre"]).strip().lower()] = float(salario) / 160.0

    avg_rate = sum(cargo_rates.values()) / len(cargo_rates) if cargo_rates else 0.0
    user_rates: Dict[str, float] = {}
    if usuarios_coll is not None and cargo_rates:
        for u in usuarios_coll.find(t_filter, {"_id": 1, "cargo": 1}):
            c_name = str(u.get("cargo") or "").strip().lower()
            if c_name in cargo_rates:
                user_rates[str(u["_id"])] = cargo_rates[c_name]
    return user_rates, avg_rate


def _compute_tramite_timings(
    tramite: Dict[str, Any],
    ordered_regs: List[Dict[str, Any]],
    user_rates: Dict[str, float],
    avg_rate: float,
    now_utc: datetime,
    sla_horas_meta: float,
) -> Dict[str, Any]:
    """Calculates real cycle, touch, inter-step wait, labor cost, and SLA status for one tramite."""
    estado = str(tramite.get("estado") or "INICIADO").upper()
    reg_starts = [r["asignadoEn"] for r in ordered_regs if isinstance(r.get("asignadoEn"), datetime)]
    reg_ends = [r["completadoEn"] for r in ordered_regs if isinstance(r.get("completadoEn"), datetime)]

    t_ini = tramite.get("iniciadoEn") if isinstance(tramite.get("iniciadoEn"), datetime) else None
    t_fin = tramite.get("finalizadoEn") if isinstance(tramite.get("finalizadoEn"), datetime) else None

    start_dt = min(reg_starts) if reg_starts else t_ini
    if t_ini and start_dt and t_ini < start_dt:
        start_dt = t_ini

    end_dt = t_fin or (max(reg_ends) if (estado in COMPLETED_STATES and reg_ends) else None)

    touch_s = 0.0
    wait_s = 0.0
    labor_cost_bs = 0.0
    for idx, reg in enumerate(ordered_regs):
        asig = reg.get("asignadoEn")
        comp = reg.get("completadoEn")
        if isinstance(asig, datetime) and isinstance(comp, datetime) and comp >= asig:
            dur_s = (comp - asig).total_seconds()
            touch_s += dur_s
            rate = user_rates.get(str(reg.get("ejecutadoPorId") or ""), avg_rate)
            labor_cost_bs += (dur_s / 3600.0) * rate
            if idx + 1 < len(ordered_regs):
                next_asig = ordered_regs[idx + 1].get("asignadoEn")
                if isinstance(next_asig, datetime) and next_asig > comp:
                    wait_s += (next_asig - comp).total_seconds()

    cycle_h: Optional[float] = None
    if estado in COMPLETED_STATES and isinstance(start_dt, datetime) and isinstance(end_dt, datetime) and end_dt >= start_dt:
        cycle_h = (end_dt - start_dt).total_seconds() / 3600.0

    elapsed_active_h = 0.0
    last_reg = ordered_regs[-1] if ordered_regs else None
    if estado in ACTIVE_STATES:
        ref_dt = (
            last_reg.get("asignadoEn")
            if last_reg and isinstance(last_reg.get("asignadoEn"), datetime)
            else start_dt
        )
        if isinstance(ref_dt, datetime) and now_utc >= ref_dt:
            elapsed_active_h = (now_utc - ref_dt).total_seconds() / 3600.0

    breaches_sla = (
        (cycle_h is not None and cycle_h > sla_horas_meta)
        or (estado in ACTIVE_STATES and elapsed_active_h > sla_horas_meta)
    )

    return {
        "estado": estado,
        "start_dt": start_dt,
        "end_dt": end_dt,
        "cycle_h": cycle_h,
        "touch_h": touch_s / 3600.0,
        "wait_h": wait_s / 3600.0,
        "labor_cost_bs": labor_cost_bs,
        "elapsed_active_h": elapsed_active_h,
        "last_reg": last_reg,
        "breaches_sla": breaches_sla,
    }


def _empty_flowpulse_payload(sla_horas_meta: float, politicas_disponibles: List[Dict[str, Any]]) -> Dict[str, Any]:
    """Returns an honest zeroed payload when a tenant/filter has no matching records."""
    return {
        "kpis": {
            "hasData": False,
            "tatHoras": 0.0,
            "tatDelta": None,
            "tatMeta": sla_horas_meta,
            "medianaHoras": 0.0,
            "p90Horas": 0.0,
            "tasaCumplimientoSla": 0.0,
            "slaDelta": None,
            "dentroSla": 0,
            "fueraSla": 0,
            "slaEvaluados": 0,
            "slaObjetivo": 90.0,
            "volumenTotal": 0,
            "volumenCerrados": 0,
            "volumenEnCurso": 0,
            "volumenPausa": 0,
            "presupuestoTotalDepartamentos": 0.0,
            "costoSalarialHoraPromedio": 0.0,
            "costoOperativoTotalBs": 0.0,
            "costoPromedioTramiteBs": 0.0,
            "indiceCuelloBotella": 0.0,
            "casosVarados": 0,
            "maxVaradoHoras": 0.0,
            "deptoCritico": "Sin datos",
        },
        "departamentos": [],
        "diagnosticoEspera": {
            "porcentajeEspera": 0.0,
            "porcentajeToque": 0.0,
            "horasEsperaProm": 0.0,
            "horasToqueProm": 0.0,
            "factoresDilacion": [],
        },
        "evolucionSemanas": {
            "semanas": [],
            "tatHoras": [],
            "tramitesCompletados": [],
            "variacionPorcentaje": None,
            "nota": "Sin cohortes semanales completadas para los filtros seleccionados.",
        },
        "alertas": [],
        "tramitesDesglose": [],
        "politicasDisponibles": politicas_disponibles,
    }


async def obtener_metricas_flowpulse(
    groq_client,
    politica_id: Optional[str] = None,
    tenant_id: Optional[str] = None,
    sla_horas_meta: float = 24.0,
    cluster: Optional[str] = None,
) -> Dict[str, Any]:
    """
    Calcula métricas ejecutivas 100% reales del Dashboard Analítico desde MongoDB Atlas
    con aislamiento estricto multi-tenant y dimensiones x medidas verificables.
    """
    sla_meta = float(sla_horas_meta) if sla_horas_meta and sla_horas_meta > 0 else 24.0
    now_utc = datetime.utcnow()

    tramites_coll = get_collection("tramites")
    registros_coll = get_collection("registros_actividad")
    dept_coll = get_collection("departamentos")
    pol_coll = get_collection("politicas_negocio")
    proy_coll = get_collection("proyectos")

    t_scope: Dict[str, Any] = {"tenantId": tenant_id} if tenant_id else {}

    # Catálogo real de políticas y proyectos del tenant
    politicas_map: Dict[str, Dict[str, Any]] = {}
    politicas_disponibles: List[Dict[str, Any]] = []
    proyectos_map: Dict[str, str] = {}
    if proy_coll is not None:
        for pr in proy_coll.find(t_scope, {"_id": 1, "nombre": 1}):
            proyectos_map[str(pr["_id"])] = pr.get("nombre") or "Proyecto"
    if pol_coll is not None:
        for p in pol_coll.find(t_scope, {"_id": 1, "nombre": 1, "proyectoId": 1, "estaActiva": 1}):
            pid = str(p["_id"])
            pinfo = {
                "id": pid,
                "nombre": p.get("nombre") or "Proceso sin nombre",
                "proyectoId": str(p.get("proyectoId") or ""),
                "proyectoNombre": proyectos_map.get(str(p.get("proyectoId") or ""), ""),
                "estaActiva": bool(p.get("estaActiva", False)),
            }
            politicas_map[pid] = pinfo

    if tramites_coll is None:
        return _empty_flowpulse_payload(sla_meta, [])

    # Contar trámites por política dentro del tenant para poblar el selector con datos reales
    if tenant_id or tramites_coll is not None:
        pol_counts: Dict[str, int] = defaultdict(int)
        for tr in tramites_coll.find(t_scope, {"politicaId": 1}):
            pol_counts[str(tr.get("politicaId") or "")] += 1
        seen_pids = set()
        for pid, info in politicas_map.items():
            if info["estaActiva"] or pol_counts.get(pid, 0) > 0:
                seen_pids.add(pid)
                politicas_disponibles.append({**info, "volumen": pol_counts.get(pid, 0)})
        for pid, cnt in pol_counts.items():
            if pid and pid not in seen_pids and cnt > 0:
                politicas_disponibles.append({
                    "id": pid,
                    "nombre": politicas_map.get(pid, {}).get("nombre", f"Proceso {pid[:8]}"),
                    "proyectoId": "",
                    "proyectoNombre": "",
                    "estaActiva": False,
                    "volumen": cnt,
                })
        politicas_disponibles.sort(key=lambda x: (-x["volumen"], x["nombre"]))

    q_tramites: Dict[str, Any] = dict(t_scope)
    pol_match = _build_politica_match(politica_id)
    if pol_match is not None:
        q_tramites["politicaId"] = pol_match

    all_tramites = list(tramites_coll.find(q_tramites))
    if not all_tramites:
        return _empty_flowpulse_payload(sla_meta, politicas_disponibles)

    # Cargar registros_actividad exclusivamente de estos trámites del tenant
    tramite_ids = [t["_id"] for t in all_tramites]
    regs_by_tramite: Dict[str, List[Dict[str, Any]]] = defaultdict(list)
    if registros_coll is not None and tramite_ids:
        reg_query: Dict[str, Any] = {**t_scope, "tramiteId": {"$in": [str(tid) for tid in tramite_ids]}}
        for r in registros_coll.find(reg_query):
            regs_by_tramite[str(r.get("tramiteId"))].append(r)

    for tid_key in regs_by_tramite:
        regs_by_tramite[tid_key].sort(
            key=lambda x: x["asignadoEn"] if isinstance(x.get("asignadoEn"), datetime) else datetime.max
        )

    user_rates, avg_rate = _load_cost_context(tenant_id)

    # Calcular métricas base por cada trámite
    enriched: List[Dict[str, Any]] = []
    for t in all_tramites:
        tid_str = str(t["_id"])
        ordered_regs = regs_by_tramite.get(tid_str, [])
        timings = _compute_tramite_timings(t, ordered_regs, user_rates, avg_rate, now_utc, sla_meta)
        enriched.append({"doc": t, "regs": ordered_regs, **timings})

    # Aplicar filtro real de Clúster
    cluster_norm = (cluster or "all").lower()
    if cluster_norm == "sla-breach":
        enriched = [e for e in enriched if e["breaches_sla"]]
    elif cluster_norm in ("active", "critical"):
        enriched = [e for e in enriched if e["estado"] in ACTIVE_STATES]

    if not enriched:
        return _empty_flowpulse_payload(sla_meta, politicas_disponibles)

    # KPIs agregados reales
    total_tramites = len(enriched)
    cerrados_list = [e for e in enriched if e["estado"] in COMPLETED_STATES]
    en_curso_list = [e for e in enriched if e["estado"] in ACTIVE_STATES]
    en_pausa_list = [e for e in enriched if e["estado"] in PAUSED_OR_CANCELLED_STATES]

    cerrados = len(cerrados_list)
    en_curso = len(en_curso_list)
    en_pausa = len(en_pausa_list)

    cycle_durs = sorted(e["cycle_h"] for e in cerrados_list if e["cycle_h"] is not None)
    tat_calc = round(sum(cycle_durs) / len(cycle_durs), 1) if cycle_durs else 0.0
    mediana_calc = round(cycle_durs[len(cycle_durs) // 2], 1) if cycle_durs else 0.0
    p90_idx = min(len(cycle_durs) - 1, int(len(cycle_durs) * 0.9)) if cycle_durs else 0
    p90_calc = round(cycle_durs[p90_idx], 1) if cycle_durs else 0.0

    # SLA real evaluado sobre trámites con ciclo medible + activos que ya vencieron meta
    sla_eval = [e for e in cerrados_list if e["cycle_h"] is not None] + [
        e for e in en_curso_list if e["elapsed_active_h"] > sla_meta
    ]
    dentro_sla = sum(1 for e in sla_eval if not e["breaches_sla"])
    fuera_sla = len(sla_eval) - dentro_sla
    tasa_sla = round((dentro_sla / len(sla_eval)) * 100.0, 1) if sla_eval else 0.0

    # Catálogo real de departamentos del tenant
    dept_docs = list(dept_coll.find(t_scope)) if dept_coll is not None else []
    dept_map: Dict[str, Dict[str, Any]] = {str(d["_id"]): d for d in dept_docs}
    presupuesto_total = round(
        sum(float(d.get("presupuesto") or 0.0) for d in dept_docs), 2
    )

    # Costo operativo real calculado desde cargos.salarioBase / 160h y horas ejecutadas
    costo_operativo_total = round(sum(e["labor_cost_bs"] for e in enriched), 2)
    costo_prom_tramite = round(costo_operativo_total / total_tramites, 2) if total_tramites > 0 else 0.0

    # Dimensión 1: Departamentos × Medidas Reales
    regs_filtered = [r for e in enriched for r in e["regs"]]
    dept_groups: Dict[str, List[Dict[str, Any]]] = defaultdict(list)
    for e in enriched:
        for idx, r in enumerate(e["regs"]):
            did = str(r.get("departamentoId") or "")
            if not did:
                continue
            wait_step_h = 0.0
            if idx > 0:
                prev_comp = e["regs"][idx - 1].get("completadoEn")
                cur_asig = r.get("asignadoEn")
                if isinstance(prev_comp, datetime) and isinstance(cur_asig, datetime) and cur_asig > prev_comp:
                    wait_step_h = (cur_asig - prev_comp).total_seconds() / 3600.0
            dept_groups[did].append({"reg": r, "wait_h": wait_step_h})

    departamentos: List[Dict[str, Any]] = []
    for d_id, items in dept_groups.items():
        d_doc = dept_map.get(d_id, {})
        d_nom = d_doc.get("nombre") or f"Depto {d_id[:8]}"
        presupuesto_depto = round(float(d_doc.get("presupuesto") or 0.0), 2)

        done_touch: List[float] = []
        waits: List[float] = []
        activos_depto = 0
        ejecuciones_hecho = 0
        for item in items:
            r = item["reg"]
            st = str(r.get("estado") or "").upper()
            if st in ("PENDIENTE", "EN_PROGRESO"):
                activos_depto += 1
            asig, comp = r.get("asignadoEn"), r.get("completadoEn")
            if st == "HECHO":
                ejecuciones_hecho += 1
            if isinstance(asig, datetime) and isinstance(comp, datetime) and comp >= asig:
                done_touch.append((comp - asig).total_seconds() / 3600.0)
                waits.append(item["wait_h"])

        tiempo_toque = round(sum(done_touch) / len(done_touch), 2) if done_touch else 0.0
        tiempo_espera = round(sum(waits) / len(waits), 2) if waits else 0.0
        tiempo_total = round(tiempo_toque + tiempo_espera, 2)

        step_sla_ok = sum(1 for t_h, w_h in zip(done_touch, waits) if (t_h + w_h) <= sla_meta)
        sla_cumplimiento = round((step_sla_ok / len(done_touch)) * 100.0, 1) if done_touch else 100.0
        nivel = "OPTIMAL" if sla_cumplimiento >= 90 else ("NORMAL" if sla_cumplimiento >= 75 else "CRITICAL")
        estado_lbl = (
            f"{sla_cumplimiento}% en rango ({'Óptimo' if nivel == 'OPTIMAL' else ('Moderado' if nivel == 'NORMAL' else 'Crítico')})"
        )

        departamentos.append({
            "id": d_id,
            "nombre": d_nom,
            "slaPorcentaje": sla_cumplimiento,
            "slaEstado": estado_lbl,
            "slaNivel": nivel,
            "tiempoTotal": tiempo_total,
            "metaSla": sla_meta,
            "tiempoToque": tiempo_toque,
            "tiempoEspera": tiempo_espera,
            "porcentajeBarra": min(round((tiempo_total / sla_meta) * 100.0, 1), 100.0) if sla_meta > 0 else 0.0,
            "casosActivos": activos_depto,
            "ejecucionesTotal": len(items),
            "ejecucionesHecho": ejecuciones_hecho,
            "presupuesto": presupuesto_depto,
        })

    departamentos.sort(key=lambda x: (x["tiempoTotal"], x["casosActivos"], x["ejecucionesTotal"]), reverse=True)
    depto_critico = departamentos[0]["nombre"] if departamentos else "Sin datos"

    # Dimensión 2: Evolución Semanal ISO real (últimas 6 cohortes semanales con cierres)
    weekly_buckets: Dict[str, List[float]] = defaultdict(list)
    for e in cerrados_list:
        if e["cycle_h"] is not None and isinstance(e["end_dt"], datetime):
            iso_yr, iso_wk, _ = e["end_dt"].isocalendar()
            weekly_buckets[f"{iso_yr}-S{iso_wk:02d}"].append(e["cycle_h"])

    sorted_weeks = sorted(weekly_buckets.keys())[-6:]
    semanas_lbls = sorted_weeks
    semanas_tats = [round(sum(weekly_buckets[w]) / len(weekly_buckets[w]), 1) for w in sorted_weeks]
    semanas_vols = [len(weekly_buckets[w]) for w in sorted_weeks]

    tat_delta: Optional[float] = None
    sla_delta: Optional[float] = None
    variacion_serie: Optional[float] = None
    if len(semanas_tats) >= 2 and semanas_tats[0] > 0:
        variacion_serie = round(((semanas_tats[-1] - semanas_tats[0]) / semanas_tats[0]) * 100.0, 1)
    if len(semanas_tats) >= 2 and semanas_tats[-2] > 0:
        tat_delta = round(((semanas_tats[-1] - semanas_tats[-2]) / semanas_tats[-2]) * 100.0, 1)
        prev_wk_vals = weekly_buckets[sorted_weeks[-2]]
        last_wk_vals = weekly_buckets[sorted_weeks[-1]]
        prev_sla = (sum(1 for v in prev_wk_vals if v <= sla_meta) / len(prev_wk_vals)) * 100.0
        last_sla = (sum(1 for v in last_wk_vals if v <= sla_meta) / len(last_wk_vals)) * 100.0
        sla_delta = round(last_sla - prev_sla, 1)

    if len(semanas_lbls) >= 2:
        nota_evo = (
            f"Serie real de {len(semanas_lbls)} semanas ({semanas_lbls[0]} a {semanas_lbls[-1]}): "
            f"variación de {variacion_serie:+.1f}% en TAT sobre {sum(semanas_vols)} trámites cerrados."
        )
    elif len(semanas_lbls) == 1:
        nota_evo = f"Cohorte {semanas_lbls[0]}: {semanas_vols[0]} trámites completados (TAT {semanas_tats[0]}h)."
    else:
        nota_evo = "Sin cohortes semanales completadas aún."

    # Dimensión 3: Diagnóstico Real Espera vs Toque + Top Actividades Cuello de Botella
    touch_samples = [e["touch_h"] for e in cerrados_list if e["touch_h"] > 0 or e["wait_h"] > 0]
    wait_samples = [e["wait_h"] for e in cerrados_list if e["touch_h"] > 0 or e["wait_h"] > 0]
    sum_touch = sum(touch_samples)
    sum_wait = sum(wait_samples)
    sum_total_tw = sum_touch + sum_wait
    pct_touch = round((sum_touch / sum_total_tw) * 100.0, 1) if sum_total_tw > 0 else 0.0
    pct_wait = round(100.0 - pct_touch, 1) if sum_total_tw > 0 else 0.0
    avg_touch_h = round(sum_touch / len(touch_samples), 2) if touch_samples else 0.0
    avg_wait_h = round(sum_wait / len(wait_samples), 2) if wait_samples else 0.0

    act_stats: Dict[str, Dict[str, Any]] = {}
    for r in regs_filtered:
        a_nom = r.get("actividadNombre") or r.get("actividadId") or "Actividad"
        d_id = str(r.get("departamentoId") or "")
        entry = act_stats.setdefault(a_nom, {
            "durs": [],
            "activos": 0,
            "total": 0,
            "depto": dept_map.get(d_id, {}).get("nombre", "Sin departamento"),
        })
        entry["total"] += 1
        if str(r.get("estado") or "").upper() in ("PENDIENTE", "EN_PROGRESO"):
            entry["activos"] += 1
        asig, comp = r.get("asignadoEn"), r.get("completadoEn")
        if isinstance(asig, datetime) and isinstance(comp, datetime) and comp >= asig:
            entry["durs"].append((comp - asig).total_seconds() / 3600.0)

    factores_dilacion = []
    for a_nom, st in act_stats.items():
        avg_a = round(sum(st["durs"]) / len(st["durs"]), 2) if st["durs"] else 0.0
        factores_dilacion.append({
            "titulo": a_nom,
            "impactoHoras": avg_a,
            "depto": st["depto"],
            "ejecuciones": st["total"],
            "activos": st["activos"],
            "descripcion": f"{st['depto']} • {st['total']} ejecuciones reales ({st['activos']} en cola activa).",
        })
    factores_dilacion.sort(key=lambda x: (x["impactoHoras"], x["activos"]), reverse=True)
    factores_dilacion = factores_dilacion[:3]

    # Dimensión 4: Alertas Tempranas Reales (trámites activos ordenados por mayor antigüedad real)
    en_curso_sorted = sorted(en_curso_list, key=lambda x: x["elapsed_active_h"], reverse=True)
    max_varado_h = round(en_curso_sorted[0]["elapsed_active_h"], 1) if en_curso_sorted else 0.0
    casos_varados = sum(1 for e in en_curso_list if e["elapsed_active_h"] > sla_meta)

    alertas: List[Dict[str, Any]] = []
    for ep in en_curso_sorted[:5]:
        t = ep["doc"]
        cod = t.get("codigoSeguimiento") or f"WF-{str(t.get('_id', ''))[:8]}"
        cli = t.get("clienteNombre") or "Cliente"
        last_r = ep["last_reg"]
        depto_id = str(last_r.get("departamentoId") or "") if last_r else ""
        depto_nom = dept_map.get(depto_id, {}).get("nombre") or "Sin etapa asignada"
        act_nom = (last_r.get("actividadNombre") or "Inicio de flujo") if last_r else "Pendiente de asignación"
        hrs_varado = round(ep["elapsed_active_h"], 1)
        sev = "CRITICAL" if hrs_varado > sla_meta * 1.5 else ("WARNING" if hrs_varado > sla_meta else "INFO")
        alertas.append({
            "id": str(t.get("_id", cod)),
            "codigo": f"#{cod}",
            "codigoRaw": cod,
            "politicaId": str(t.get("politicaId") or ""),
            "titulo": f"{cli} — Etapa: {act_nom}",
            "varadoHoras": hrs_varado,
            "depto": depto_nom,
            "accion": "Gestionar",
            "icono": "arrow_forward",
            "severidad": sev,
        })

    # Dimensión 5: Desglose Operativo Real por Tipología de Trámite (agrupado por politicaId)
    pol_buckets: Dict[str, List[Dict[str, Any]]] = defaultdict(list)
    for e in enriched:
        pol_buckets[str(e["doc"].get("politicaId") or "SIN_POLITICA")].append(e)

    tramites_desglose: List[Dict[str, Any]] = []
    for pid, items in pol_buckets.items():
        pinfo = politicas_map.get(pid, {})
        p_nom = pinfo.get("nombre") or f"Proceso {pid[:8]}"
        proy_id = pinfo.get("proyectoId") or ""
        proy_nom = pinfo.get("proyectoNombre") or ""

        vol = len(items)
        comp_items = [x for x in items if x["estado"] in COMPLETED_STATES]
        act_items = [x for x in items if x["estado"] in ACTIVE_STATES]

        c_durs = [x["cycle_h"] for x in comp_items if x["cycle_h"] is not None]
        t_durs = [x["touch_h"] for x in comp_items if x["touch_h"] > 0 or x["wait_h"] > 0]
        w_durs = [x["wait_h"] for x in comp_items if x["touch_h"] > 0 or x["wait_h"] > 0]

        avg_cycle = round(sum(c_durs) / len(c_durs), 1) if c_durs else 0.0
        avg_wait_p = round(sum(w_durs) / len(w_durs), 1) if w_durs else 0.0
        tot_tw_p = sum(t_durs) + sum(w_durs)
        pct_wait_p = round((sum(w_durs) / tot_tw_p) * 100.0, 1) if tot_tw_p > 0 else 0.0

        eval_p = [x for x in comp_items if x["cycle_h"] is not None] + [
            x for x in act_items if x["elapsed_active_h"] > sla_meta
        ]
        ok_p = sum(1 for x in eval_p if not x["breaches_sla"])
        sla_p = round((ok_p / len(eval_p)) * 100.0, 1) if eval_p else 0.0

        dept_counter: Dict[str, int] = defaultdict(int)
        for x in items:
            for r in x["regs"]:
                did = str(r.get("departamentoId") or "")
                if did:
                    dept_counter[did] += 1
        main_did = max(dept_counter, key=dept_counter.get) if dept_counter else ""
        main_depto = dept_map.get(main_did, {}).get("nombre") or "Múltiples áreas"

        costo_p = round(sum(x["labor_cost_bs"] for x in items), 2)
        en_riesgo = sla_p < 85.0 or len(act_items) > 0 and any(x["elapsed_active_h"] > sla_meta for x in act_items)
        estado_txt = "Con retrasos SLA" if en_riesgo else ("En rango SLA" if eval_p else "Sin cierres")

        tramites_desglose.append({
            "id": pid,
            "politicaId": pid,
            "proyectoId": proy_id,
            "proyectoNombre": proy_nom,
            "nombre": p_nom,
            "codigo": f"{proy_nom + ' • ' if proy_nom else ''}{len(comp_items)} completados / {len(act_items)} activos",
            "icono": "account_tree",
            "iconoColor": "text-rose-500" if en_riesgo else "text-emerald-500",
            "depto": main_depto,
            "volumen": vol,
            "completados": len(comp_items),
            "activos": len(act_items),
            "tiempoPromedio": f"{avg_cycle}h",
            "tiempoPromedioVal": avg_cycle,
            "tiempoEspera": f"{avg_wait_p}h ({pct_wait_p}%)",
            "cumplimientoSla": f"{sla_p}%",
            "cumplimientoSlaVal": sla_p,
            "costoOperativoBs": costo_p,
            "estado": estado_txt,
            "estadoClase": (
                "bg-rose-500/10 text-rose-400 border border-rose-500/20 font-semibold"
                if en_riesgo
                else "bg-emerald-500/10 text-emerald-400 border border-emerald-500/20 font-semibold"
            ),
            "dotColor": "bg-rose-500" if en_riesgo else "bg-emerald-500",
        })

    tramites_desglose.sort(key=lambda x: x["volumen"], reverse=True)

    return {
        "kpis": {
            "hasData": True,
            "tatHoras": tat_calc,
            "tatDelta": tat_delta,
            "tatMeta": sla_meta,
            "medianaHoras": mediana_calc,
            "p90Horas": p90_calc,
            "tasaCumplimientoSla": tasa_sla,
            "slaDelta": sla_delta,
            "dentroSla": dentro_sla,
            "fueraSla": fuera_sla,
            "slaEvaluados": len(sla_eval),
            "slaObjetivo": 90.0,
            "volumenTotal": total_tramites,
            "volumenCerrados": cerrados,
            "volumenEnCurso": en_curso,
            "volumenPausa": en_pausa,
            "presupuestoTotalDepartamentos": presupuesto_total,
            "costoSalarialHoraPromedio": round(avg_rate, 2),
            "costoOperativoTotalBs": costo_operativo_total,
            "costoPromedioTramiteBs": costo_prom_tramite,
            "indiceCuelloBotella": round((casos_varados / en_curso) * 100.0, 1) if en_curso > 0 else 0.0,
            "casosVarados": casos_varados,
            "maxVaradoHoras": max_varado_h,
            "deptoCritico": depto_critico,
        },
        "departamentos": departamentos,
        "diagnosticoEspera": {
            "porcentajeEspera": pct_wait,
            "porcentajeToque": pct_touch,
            "horasEsperaProm": avg_wait_h,
            "horasToqueProm": avg_touch_h,
            "factoresDilacion": factores_dilacion,
        },
        "evolucionSemanas": {
            "semanas": semanas_lbls,
            "tatHoras": semanas_tats,
            "tramitesCompletados": semanas_vols,
            "variacionPorcentaje": variacion_serie,
            "nota": nota_evo,
        },
        "alertas": alertas,
        "tramitesDesglose": tramites_desglose,
        "politicasDisponibles": politicas_disponibles,
    }
