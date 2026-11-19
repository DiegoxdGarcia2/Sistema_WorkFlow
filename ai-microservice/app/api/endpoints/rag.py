import io
import logging
import math
import re
import uuid
from collections import Counter
from datetime import datetime, timezone
from typing import List, Dict, Any, Optional
from fastapi import APIRouter, File, Form, UploadFile, HTTPException
from pydantic import BaseModel, Field

from database import get_collection
from app.core.config import groq_client, GROQ_MODEL

router = APIRouter()
log = logging.getLogger(__name__)

# Almacenamiento en memoria fallback cuando MongoDB no está disponible (ej. tests unitarios aislados)
_MEMORY_RAG_STORE: List[Dict[str, Any]] = []

_STOPWORDS_ES = {
    "de", "la", "que", "el", "en", "y", "a", "los", "del", "se", "las", "por", "un",
    "para", "con", "no", "una", "su", "al", "lo", "como", "mas", "pero", "sus", "le",
    "ya", "o", "este", "si", "porque", "esta", "entre", "cuando", "muy", "sin", "sobre",
}


def _tokenize(text: str) -> List[str]:
    tokens = re.findall(r"[a-zA-ZáéíóúñÁÉÍÓÚÑ0-9]{3,}", (text or "").lower())
    return [t for t in tokens if t not in _STOPWORDS_ES]


def _compute_tf_vector(text: str) -> Dict[str, float]:
    tokens = _tokenize(text)
    if not tokens:
        return {}
    counts = Counter(tokens)
    norm = math.sqrt(sum(c * c for c in counts.values())) or 1.0
    return {tok: round(cnt / norm, 6) for tok, cnt in counts.items()}


def _cosine_similarity(vec_a: Dict[str, float], vec_b: Dict[str, float]) -> float:
    if not vec_a or not vec_b:
        return 0.0
    if len(vec_a) > len(vec_b):
        vec_a, vec_b = vec_b, vec_a
    return sum(w * vec_b.get(tok, 0.0) for tok, w in vec_a.items())


def _chunk_text(text: str, chunk_size: int = 550, overlap: int = 80) -> List[str]:
    clean = re.sub(r"\r\n", "\n", (text or "")).strip()
    if not clean:
        return []
    # Intentar dividir primero por Artículos o Secciones si existen
    sections = re.split(r"(?=\n?(?:Art[ií]culo|ART[IÍ]CULO|Secci[oó]n|CAP[IÍ]TULO)\s+\d+)", clean)
    chunks: List[str] = []
    for sec in sections:
        sec = sec.strip()
        if not sec:
            continue
        if len(sec) <= chunk_size:
            chunks.append(sec)
        else:
            start = 0
            while start < len(sec):
                end = min(len(sec), start + chunk_size)
                chunks.append(sec[start:end].strip())
                if end == len(sec):
                    break
                start = max(start + 1, end - overlap)
    return chunks


class IndexDocumentRequest(BaseModel):
    tenant_id: str
    titulo: str
    categoria: str = "REGLAMENTO"
    contenido_texto: str


def _persist_chunks(tenant_id: str, titulo: str, categoria: str, text: str) -> int:
    chunks = _chunk_text(text)
    if not chunks:
        return 0
    docs = []
    now_iso = datetime.now(timezone.utc).isoformat()
    for idx, ch in enumerate(chunks):
        docs.append({
            "_id": str(uuid.uuid4()),
            "tenantId": tenant_id,
            "titulo": titulo,
            "categoria": categoria,
            "chunkIndex": idx,
            "contenido": ch,
            "vector": _compute_tf_vector(f"{titulo} {ch}"),
            "creadoEn": now_iso,
        })

    coll = get_collection("rag_document_chunks")
    if coll is not None:
        coll.insert_many(docs)
    else:
        _MEMORY_RAG_STORE.extend(docs)
    return len(docs)


@router.post("/rag/index-document")
async def index_document(req: IndexDocumentRequest):
    if not req.contenido_texto.strip():
        raise HTTPException(status_code=400, detail="El contenido de texto para indexar está vacío.")
    count = _persist_chunks(req.tenant_id, req.titulo, req.categoria, req.contenido_texto)
    return {
        "status": "indexed",
        "tenantId": req.tenant_id,
        "titulo": req.titulo,
        "indexedChunks": count,
    }


@router.post("/rag/index-pdf")
async def index_pdf(
    file: UploadFile = File(...),
    tenant_id: str = Form(...),
    titulo: str = Form(""),
    categoria: str = Form("REGLAMENTO"),
):
    raw = await file.read()
    fname = file.filename or "reglamento.pdf"
    if fname.lower().endswith(".pdf"):
        from pypdf import PdfReader
        reader = PdfReader(io.BytesIO(raw))
        text = "\n".join(page.extract_text() or "" for page in reader.pages[:40]).strip()
    else:
        text = raw.decode("utf-8", errors="ignore").strip()

    if not text:
        raise HTTPException(status_code=400, detail="No se pudo extraer texto legible del documento.")

    doc_title = titulo.strip() or fname
    count = _persist_chunks(tenant_id, doc_title, categoria, text)
    return {
        "status": "indexed",
        "tenantId": tenant_id,
        "titulo": doc_title,
        "indexedChunks": count,
    }


class QueryPrecedentsRequest(BaseModel):
    tenant_id: str
    consulta: str
    datos_tramite: Dict[str, Any] = Field(default_factory=dict)
    top_k: int = 4


@router.post("/rag/query-precedents")
async def query_precedents(req: QueryPrecedentsRequest):
    query_text = req.consulta
    if req.datos_tramite:
        query_text += " " + " ".join(f"{k} {v}" for k, v in req.datos_tramite.items())
    q_vec = _compute_tf_vector(query_text)

    coll = get_collection("rag_document_chunks")
    if coll is not None:
        raw_chunks = list(coll.find({"tenantId": req.tenant_id}))
    else:
        raw_chunks = [c for c in _MEMORY_RAG_STORE if c.get("tenantId") == req.tenant_id]

    scored = []
    for ch in raw_chunks:
        sim = _cosine_similarity(q_vec, ch.get("vector") or {})
        if sim > 0.0:
            scored.append((sim, ch))
    scored.sort(key=lambda item: item[0], reverse=True)
    top_chunks = scored[: max(1, req.top_k)]

    citas_normativas = [
        {
            "titulo": ch.get("titulo", "Normativa"),
            "categoria": ch.get("categoria", "REGLAMENTO"),
            "chunkIndex": ch.get("chunkIndex", 0),
            "relevancia": round(sim * 100, 1),
            "extracto": ch.get("contenido", ""),
        }
        for sim, ch in top_chunks
    ]

    # Buscar resoluciones/trámites históricos similares del Tenant como precedentes
    precedentes = []
    tramites_coll = get_collection("tramites")
    if tramites_coll is not None:
        try:
            hist = list(
                tramites_coll.find(
                    {"tenantId": req.tenant_id, "estado": "COMPLETADO"},
                    {"_id": 1, "codigoSeguimiento": 1, "clienteNombre": 1, "politicaId": 1, "finalizadoEn": 1},
                ).limit(20)
            )
            for t in hist[:3]:
                precedentes.append({
                    "tramiteId": str(t.get("_id")),
                    "codigoSeguimiento": t.get("codigoSeguimiento") or str(t.get("_id")),
                    "cliente": t.get("clienteNombre") or "Histórico",
                    "estado": "COMPLETADO",
                })
        except Exception as err:
            log.debug("No se pudieron consultar precedentes históricos: %s", err)

    context_citas = "\n\n".join(
        f"[{c['titulo']} | Relevancia {c['relevancia']}%]: {c['extracto']}" for c in citas_normativas
    ) or "No existen fragmentos normativos indexados aún para este Tenant."

    respuesta_redaccion = ""
    if groq_client and citas_normativas:
        try:
            resp = groq_client.chat.completions.create(
                model=GROQ_MODEL,
                messages=[
                    {
                        "role": "system",
                        "content": (
                            "Eres un Copiloto Normativo y Jurídico BPM. Redacta un párrafo formal de fundamentación "
                            "en español citando explícitamente los artículos y normativas proporcionadas en el contexto."
                        ),
                    },
                    {
                        "role": "user",
                        "content": f"Consulta/Caso actual: {req.consulta}\n\nFragmentos Normativos:\n{context_citas}",
                    },
                ],
                temperature=0.2,
                max_tokens=700,
            )
            respuesta_redaccion = (resp.choices[0].message.content or "").strip()
        except Exception as err:
            log.warning("Fallback plantilla RAG por error LLM: %s", err)

    if not respuesta_redaccion:
        if citas_normativas:
            primera = citas_normativas[0]
            respuesta_redaccion = (
                f"De conformidad con lo establecido en **{primera['titulo']}** "
                f"(relevancia {primera['relevancia']}%), se fundamenta la presente actuación administrativa "
                f"considerando: \"{primera['extracto'][:280]}...\"."
            )
        else:
            respuesta_redaccion = (
                "No se encontraron normativas indexadas para este Tenant. "
                "Indexa un reglamento o manual institucional en el panel RAG para recibir citas automáticas."
            )

    return {
        "respuestaRedaccion": respuesta_redaccion,
        "citasNormativas": citas_normativas,
        "precedentesSimilares": precedentes,
    }
