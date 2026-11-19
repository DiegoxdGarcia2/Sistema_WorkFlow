import os
import sys
import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from main import app
import app.api.endpoints.vision as vision_mod
import app.api.endpoints.workflow_gen as wf_mod
import app.api.endpoints.rag as rag_mod

client = TestClient(app)


def test_vision_verify_and_damage_assessment(monkeypatch):
    # Forzar fallback determinista sin llamadas de red externas
    monkeypatch.setattr(vision_mod, "groq_client", None)

    resp = client.post(
        "/api/ai/vision/verify-document",
        data={"requisitos_esperados": "Cedula de Identidad", "campos_esperados": "numeroDocumento"},
        files={"file": ("cedula_identidad.png", b"PNG" + b"X" * 1500, "image/png")},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["valido"] is True
    assert body["scoreValidez"] >= 70

    dmg = client.post(
        "/api/ai/vision/damage-assessment",
        data={"descripcion_cliente": "El medidor esta quemado y saca chispa"},
        files={"file": ("medidor_quemado.jpg", b"JPG" + b"Y" * 1500, "image/jpeg")},
    )
    assert dmg.status_code == 200
    dmg_body = dmg.json()
    assert dmg_body["severidad"] == "CRITICA"
    assert dmg_body["prioridadSugerida"] == "URGENTE"


def test_workflow_from_pdf_and_agent_node(monkeypatch):
    monkeypatch.setattr(wf_mod, "groq_client", None)

    wf_resp = client.post(
        "/api/ai/workflow/from-pdf",
        data={
            "nombre_proceso": "Aprobación de Viáticos",
            "texto_normativo": "Artículo 1: Solicitud inicial. Artículo 2: Si monto > 5000 requiere firma gerencial.",
        },
    )
    assert wf_resp.status_code == 200
    politica = wf_resp.json()["politica"]
    assert politica["nombre"] == "Aprobación de Viáticos"
    assert len(politica["calles"]) >= 2
    assert len(politica["transiciones"]) >= 4

    unrelated_resp = client.post(
        "/api/ai/workflow/from-pdf",
        data={
            "nombre_proceso": "Trabajo Universitario",
            "texto_normativo": (
                "Universidad Autónoma Gabriel René Moreno. Facultad de Ciencias de la Computación. "
                "Carrera de Ingeniería en Sistemas. Trabajo de investigación y monografía sobre leyes bolivianas. "
                "Docente: Ing. Pérez. Bibliografía general del curso."
            ),
        },
    )
    assert unrelated_resp.status_code == 422
    assert "detail" in unrelated_resp.json()
    assert len(unrelated_resp.json()["detail"]) > 10

    agent_resp = client.post(
        "/api/ai/agent/execute-node",
        json={
            "tramite_id": "tr-123",
            "politica_nombre": "Aprobación de Viáticos",
            "actividad_nombre": "Dictamen IA",
            "instruccion": "Verifica monto y genera borrador.",
            "datos_formulario": {"solicitante": "Carlos", "monto": 6200},
        },
    )
    assert agent_resp.status_code == 200
    agent_body = agent_resp.json()
    assert "razonamiento" in agent_body
    assert "Informe Técnico Preliminar" in agent_body["borradorHtml"]


def test_rag_index_and_query_precedents(monkeypatch):
    monkeypatch.setattr(rag_mod, "groq_client", None)
    monkeypatch.setattr(rag_mod, "get_collection", lambda name: None)
    rag_mod._MEMORY_RAG_STORE.clear()

    idx = client.post(
        "/api/ai/rag/index-document",
        json={
            "tenant_id": "tenant-rag-test",
            "titulo": "Reglamento Interno de Conexiones Eléctricas",
            "categoria": "REGLAMENTO",
            "contenido_texto": (
                "Artículo 14: Para nuevas acometidas superiores a 10 kVA es obligatorio presentar "
                "planos firmados por ingeniero eléctrico y certificado de inspección técnica previa."
            ),
        },
    )
    assert idx.status_code == 200
    assert idx.json()["indexedChunks"] >= 1

    qry = client.post(
        "/api/ai/rag/query-precedents",
        json={
            "tenant_id": "tenant-rag-test",
            "consulta": "requisitos para acometida de 15 kVA e inspección técnica",
            "top_k": 3,
        },
    )
    assert qry.status_code == 200
    q_body = qry.json()
    assert len(q_body["citasNormativas"]) >= 1
    assert "Artículo 14" in q_body["citasNormativas"][0]["extracto"]


def test_pdf_compiler_with_qr_seal():
    from pdf_compiler import compilar_html_a_pdf

    pdf_bytes = compilar_html_a_pdf(
        "<h1>Resolución Administrativa Nro. 001</h1><p>Aprobada.</p>",
        tramite_id="tr-999",
        codigo_seguimiento="CRE-00999",
        documento_id="doc-abc-123",
        verify_url="http://localhost:4200/tracking/verify/doc-abc-123",
        firmantes=[
            {"nombre": "Diego García", "actividad": "Aprobación Gerencial", "hashFirma": "abcdef1234567890"}
        ],
    )
    assert pdf_bytes.startswith(b"%PDF-")
    assert len(pdf_bytes) > 2000
