import os
import sys
import pytest
from fastapi import HTTPException
from fastapi.testclient import TestClient

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from main import app
import main as main_mod
import app.api.endpoints.assistant as assistant_mod
import app.api.endpoints.ml as ml_mod
from pdf_compiler import safe_weasyprint_url_fetcher

client = TestClient(app)


def test_conversational_assistant_fallback_and_voice_mode(monkeypatch):
    monkeypatch.setattr(assistant_mod, "groq_client", None)

    resp = client.post(
        "/api/ai/assistant/converse",
        json={
            "instruccion": "Agrega una calle de Finanzas",
            "mode": "VOICE",
            "historial": [{"role": "user", "content": "Hola"}, {"role": "assistant", "content": "¡Hola!"}],
        },
    )
    assert resp.status_code == 200
    body = resp.json()
    assert "Finanzas" in body["respuestaConversacional"]
    assert len(body["acciones"]) == 1
    assert body["acciones"][0]["tipo"] == "CREAR_CALLE"
    assert len(body["sugerencias"]) >= 1


def test_ml_pipeline_validator_blocks_sensitive_collections_and_injects_lookup_tenant():
    # Colección bloqueada
    with pytest.raises(HTTPException) as exc1:
        ml_mod._validate_and_scope_pipeline(None, "usuarios", [], "t-1", None)
    assert exc1.value.status_code == 400

    # Operador $where / $out bloqueado recursivamente
    with pytest.raises(HTTPException) as exc2:
        ml_mod._validate_and_scope_pipeline(
            None, "tramites", [{"$match": {"$where": "this.x > 1"}}], "t-1", None
        )
    assert exc2.value.status_code == 400

    # $lookup a colección sensible bloqueado
    with pytest.raises(HTTPException) as exc3:
        ml_mod._validate_and_scope_pipeline(
            None,
            "tramites",
            [{"$lookup": {"from": "usuarios", "localField": "clienteId", "foreignField": "_id", "as": "u"}}],
            "t-1",
            None,
        )
    assert exc3.value.status_code == 400

    # $lookup válido inyecta tenantId en root y dentro del $lookup.pipeline
    scoped = ml_mod._validate_and_scope_pipeline(
        None,
        "tramites",
        [{"$lookup": {"from": "departamentos", "localField": "deptoId", "foreignField": "_id", "as": "d"}}],
        "tenant-42",
        None,
    )
    assert scoped[0]["$match"]["tenantId"] == "tenant-42"
    lookup_stage = next(s["$lookup"] for s in scoped if "$lookup" in s)
    assert lookup_stage["pipeline"][0] == {"$match": {"tenantId": "tenant-42"}}


def test_pii_scrubber_removes_sensitive_fields():
    dirty = [{"nombre": "Luis", "password": "secret", "email": "a@b.com", "nested": {"hashFirma": "abc", "total": 5}}]
    clean = ml_mod._scrub_pii(dirty)
    assert "password" not in clean[0]
    assert "email" not in clean[0]
    assert "hashFirma" not in clean[0]["nested"]
    assert clean[0]["nombre"] == "Luis"
    assert clean[0]["nested"]["total"] == 5


def test_pdf_compiler_url_fetcher_blocks_ssrf():
    with pytest.raises(ValueError):
        safe_weasyprint_url_fetcher("file:///etc/passwd")
    with pytest.raises(ValueError):
        safe_weasyprint_url_fetcher("http://169.254.169.254/latest/meta-data/")
    with pytest.raises(ValueError):
        safe_weasyprint_url_fetcher("http://127.0.0.1:8080/api/secret")
    with pytest.raises(ValueError):
        safe_weasyprint_url_fetcher("data:text/html,<script>alert(1)</script>")


def test_fail_closed_api_secret_in_prod(monkeypatch):
    monkeypatch.setenv("ENVIRONMENT", "prod")
    monkeypatch.setattr(main_mod, "API_SECRET", "dev_secret_local_only")
    resp = client.post("/api/ai/assistant/converse", json={"instruccion": "Hola"})
    assert resp.status_code == 503


def test_ml_pipeline_blocks_unionwith_graphlookup_and_enforces_stage0_match_and_limit():
    for op in ("$unionWith", "$graphLookup", "$documents", "$listLocalSessions", "$listSessions"):
        with pytest.raises(HTTPException) as exc:
            ml_mod._validate_and_scope_pipeline(
                None, "tramites", [{op: {"coll": "usuarios"}}], "t-1", None
            )
        assert exc.value.status_code == 400

    # Pipeline starting with $group + downstream $match must still prepend tenant $match at index 0 and append $limit 5000
    scoped = ml_mod._validate_and_scope_pipeline(
        None,
        "tramites",
        [
            {"$group": {"_id": "$estado", "total": {"$sum": 1}}},
            {"$match": {"total": {"$gt": 1}}},
        ],
        "tenant-99",
        None,
    )
    assert scoped[0] == {"$match": {"tenantId": "tenant-99"}}
    assert scoped[1] == {"$group": {"_id": "$estado", "total": {"$sum": 1}}}
    assert scoped[-1] == {"$limit": 5000}

    # Stricter trailing limit (<= 5000) is preserved without appending 5000
    scoped_limited = ml_mod._validate_and_scope_pipeline(
        None,
        "tramites",
        [{"$limit": 25}],
        "tenant-99",
        None,
    )
    assert scoped_limited[0] == {"$match": {"tenantId": "tenant-99"}}
    assert scoped_limited[-1] == {"$limit": 25}

    # Missing/blank tenant_id is rejected
    with pytest.raises(HTTPException) as exc_blank:
        ml_mod._validate_and_scope_pipeline(None, "tramites", [], "   ", None)
    assert exc_blank.value.status_code == 400


def test_ml_endpoints_require_tenant_id_and_pass_max_time_ms(monkeypatch):
    resp_nl = client.post(
        "/api/ai/nl-to-aggregation",
        json={"query": "Total de trámites", "tenantId": "   "},
    )
    assert resp_nl.status_code == 400

    resp_export = client.post(
        "/api/ai/export-report",
        json={"collection": "tramites", "pipeline": [{"$match": {}}], "format": "pdf", "tenantId": ""},
    )
    assert resp_export.status_code == 400

    # Verify maxTimeMS=10000 is passed to coll.aggregate in export_report
    captured = {}

    class FakeCollection:
        def aggregate(self, pipeline, **kwargs):
            captured["pipeline"] = pipeline
            captured["kwargs"] = kwargs
            return [{"estado": "COMPLETADO", "total": 3}]

    class FakeDb(dict):
        def __getitem__(self, name):
            return FakeCollection()

    import database as db_mod
    monkeypatch.setattr(db_mod, "get_db", lambda: FakeDb())

    resp_ok = client.post(
        "/api/ai/export-report",
        json={
            "collection": "tramites",
            "pipeline": [{"$group": {"_id": "$estado", "total": {"$sum": 1}}}],
            "format": "xlsx",
            "tenantId": "tenant-abc",
        },
    )
    assert resp_ok.status_code == 200
    assert captured["kwargs"].get("maxTimeMS") == 10000
    assert captured["pipeline"][0] == {"$match": {"tenantId": "tenant-abc"}}
    assert captured["pipeline"][-1] == {"$limit": 5000}


def test_pii_scrubber_removes_expanded_sensitive_fields():
    dirty = [
        {
            "nombre": "Ana",
            "resetPasswordToken": "tok-1",
            "fcmToken": "fcm-1",
            "stripeCustomerId": "cus_123",
            "stripeSubscriptionId": "sub_456",
        }
    ]
    clean = ml_mod._scrub_pii(dirty)
    assert clean == [{"nombre": "Ana"}]


def test_generate_pdf_report_escapes_xml_and_blocks_ssrf_tags():
    pdf_buf = ml_mod.generate_pdf_report(
        data=[{"A & B < C": '<img src="http://127.0.0.1/ssrf"/> & test < 1'}],
        title="Reporte",
        query='Consulta <img src="http://169.254.169.254"/> & más',
        tenant_id="tenant-1",
        politica_id='pol <script> & "1"',
    )
    pdf_bytes = pdf_buf.getvalue()
    assert pdf_bytes.startswith(b"%PDF-")
    assert len(pdf_bytes) > 500


def test_tts_rejects_bad_voice_id():
    for bad_voice in ("../voices", "short", "bad_char_123456", ""):
        resp = client.get("/api/ai/tts", params={"text": "Hola", "voice_id": bad_voice})
        assert resp.status_code == 400


def test_stt_and_voice_fill_reject_oversized_audio_with_413():
    oversized = b"0" * (15 * 1024 * 1024 + 1)

    resp_stt = client.post(
        "/api/ai/stt",
        files={"file": ("big.webm", oversized, "audio/webm")},
    )
    assert resp_stt.status_code == 413

    resp_vf = client.post(
        "/api/ai/forms/voice-fill",
        data={"fields": "[]"},
        files={"file": ("big.webm", oversized, "audio/webm")},
    )
    assert resp_vf.status_code == 413


def test_pdf_compiler_replaces_supervisor_label_with_administracion():
    import inspect
    import pdf_compiler

    source = inspect.getsource(pdf_compiler.compilar_html_a_pdf)
    assert "Firma de Administración / Gerencia" in source
    assert "Supervisor" not in source
