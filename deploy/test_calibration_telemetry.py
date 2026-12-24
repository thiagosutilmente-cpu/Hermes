"""Testes da telemetria de calibracao. Rodar: python -m pytest deploy/test_calibration_telemetry.py"""
import os, sys, importlib, pytest

HERE = os.path.dirname(os.path.abspath(__file__))
ADM, USR, OUT = "adm-token-xyz", "usr-token-1", "usr-token-2"

@pytest.fixture()
def env(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    monkeypatch.setenv("SERVER_SIGNING_KEY", "t" * 40)
    monkeypatch.setenv("ENVIRONMENT", "test")
    monkeypatch.syspath_prepend(HERE)
    sys.modules.pop("vps_backend_complete", None)
    mod = importlib.import_module("vps_backend_complete")
    from fastapi.testclient import TestClient
    mod.init_db()
    c = mod.get_db()
    c.execute("INSERT INTO admin_sessions (token, expires_at) VALUES (?, datetime('now','+1 day'))", (ADM,))
    for cid, tok in (("ACC1", USR), ("ACC2", OUT)):
        c.execute("INSERT INTO users (customer_id, status, auth_token, expires_at) VALUES (?,?,?,datetime('now','+1 day'))", (cid, "ACTIVE", tok))
    c.commit(); c.close()
    return TestClient(mod.app)

def H(t): return {"Authorization": f"Bearer {t}"}
EV = {"ev": "offer_detected", "ts_ms": 1766577600000, "source_app": "ifood", "value_brl": 12.5, "km": 3.2, "minutes": 14,
      "bairro": "Centro", "lat": -27.5954, "lng": -48.548, "app_version": "3.2.0"}

def enroll_ok(c, consent=True):
    assert c.post("/api/v1/calibration/testers", json={"customerId": "ACC1"}, headers=H(ADM)).status_code == 200
    if consent:
        assert c.post("/api/v1/calibration/consent", json={"accepted": True}, headers=H(USR)).json() == {"tester": True, "consented": True}

def test_sem_auth_401(env):
    assert env.post("/api/v1/calibration/events", json={"events": [EV]}).status_code == 401

def test_nao_testador_nao_envia_nem_consente(env):
    assert env.post("/api/v1/calibration/events", json={"events": [EV]}, headers=H(USR)).status_code == 403
    assert env.post("/api/v1/calibration/consent", json={"accepted": True}, headers=H(USR)).status_code == 403

def test_testador_sem_consentimento_nao_envia(env):
    enroll_ok(env, consent=False)
    assert env.get("/api/v1/calibration/status", headers=H(USR)).json() == {"tester": True, "consented": False}
    assert env.post("/api/v1/calibration/events", json={"events": [EV]}, headers=H(USR)).status_code == 403

def test_envio_e_consulta_admin_com_coordenada_arredondada(env):
    enroll_ok(env)
    r = env.post("/api/v1/calibration/events", json={"events": [EV, {**EV, "ev": "decision", "decision": "aceitou", "is_merge": True, "verdict": "MESCLAR"}]}, headers=H(USR))
    assert r.json() == {"accepted": 2}
    assert env.get("/api/v1/calibration/events", headers=H(USR)).status_code in (401, 403)  # testador nao le
    q = env.get("/api/v1/calibration/events", headers=H(ADM)).json()
    assert len(q["items"]) == 2 and all(i["account_code"] == "ACC1" for i in q["items"])
    assert q["items"][0]["lat"] == -27.6 and q["items"][0]["lng"] == -48.55
    assert {s["ev"] for s in q["summary"]} == {"offer_decision" if False else "offer_detected", "decision"}
    assert len(env.get("/api/v1/calibration/events", params={"ev": "decision"}, headers=H(ADM)).json()["items"]) == 1

@pytest.mark.parametrize("bad", [
    {"nome_cliente": "Maria"}, {"endereco": "Rua A 10"}, {"telefone": "11999998888"},
    {"bairro": "Rua das Flores 123"}, {"bairro": "Maria 11999998888"}, {"marker": "a@b.com"},
    {"lat": 99.0}, {"decision": "xpto"}, {"verdict": "TALVEZ"}, {"ev": "outro"}, {"value_brl": -1}, {"source_app": "Rua X, 10"},
])
def test_rejeita_pii_e_campos_fora_do_esquema(env, bad):
    enroll_ok(env)
    r = env.post("/api/v1/calibration/events", json={"events": [{**EV, **bad}]}, headers=H(USR))
    assert r.status_code == 422
    assert env.get("/api/v1/calibration/events", headers=H(ADM)).json()["items"] == []

def test_lote_atomico_e_limite(env):
    enroll_ok(env)
    assert env.post("/api/v1/calibration/events", json={"events": [EV, {**EV, "telefone": "1"}]}, headers=H(USR)).status_code == 422
    assert env.get("/api/v1/calibration/events", headers=H(ADM)).json()["items"] == []
    assert env.post("/api/v1/calibration/events", json={"events": [EV] * 51}, headers=H(USR)).status_code == 422
    assert env.post("/api/v1/calibration/events", json={"events": []}, headers=H(USR)).status_code == 422

def test_revogar_consentimento_bloqueia_envio(env):
    enroll_ok(env)
    env.post("/api/v1/calibration/consent", json={"accepted": False}, headers=H(USR))
    assert env.post("/api/v1/calibration/events", json={"events": [EV]}, headers=H(USR)).status_code == 403

def test_so_admin_marca_testador(env):
    assert env.post("/api/v1/calibration/testers", json={"customerId": "ACC1"}, headers=H(USR)).status_code in (401, 403)
    assert env.post("/api/v1/calibration/testers", json={"customerId": "ACC1"}).status_code in (401, 403)
