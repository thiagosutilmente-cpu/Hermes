"""Testes E5b: endpoints /api/v1/billing/first-merge/*. Rodar: python -m pytest deploy/test_first_merge_e5b.py"""
import os, sys, importlib, tempfile, pytest

HERE = os.path.dirname(os.path.abspath(__file__))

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
    return mod, TestClient(mod.app)

DEV = "device-abc-12345"
Q = {"deviceId": DEV, "userUid": "u1"}
BODY = {"deviceId": DEV, "userUid": "u1", "comboId": "c1"}

def test_status_antes_e_depois_do_aceite(env):
    mod, c = env
    r = c.get("/api/v1/billing/first-merge/status", params=Q)
    assert r.status_code == 200
    assert r.json() == {"firstMergeAccepted": False, "acceptedAt": None, "trialExpiresAt": None, "chargeDue": False}
    a = c.post("/api/v1/billing/first-merge/accept", json=BODY)
    assert a.status_code == 200 and a.json()["firstMergeAccepted"] and a.json()["chargeDue"]
    assert a.json()["acceptedAt"].endswith("Z")
    assert c.get("/api/v1/billing/first-merge/status", params=Q).json() == a.json()

def test_accept_idempotente(env):
    mod, c = env
    first = c.post("/api/v1/billing/first-merge/accept", json=BODY).json()
    conn = mod.get_db()
    conn.execute("UPDATE first_merge_accepts SET accepted_at='2020-01-01 00:00:00'")
    conn.commit(); conn.close()
    again = c.post("/api/v1/billing/first-merge/accept", json={**BODY, "comboId": "outro"}).json()
    assert again["acceptedAt"] == "2020-01-01T00:00:00Z" != first["acceptedAt"]
    conn = mod.get_db()
    assert conn.execute("SELECT COUNT(*) FROM first_merge_accepts").fetchone()[0] == 1
    conn.close()

def test_trial_ativo_sem_aceite_nao_cobra_e_expirado_cobra(env):
    mod, c = env
    assert c.post("/api/v1/trial/start", json={"deviceId": DEV, "userUid": "u1"}).status_code == 200
    s = c.get("/api/v1/billing/first-merge/status", params=Q).json()
    assert s["trialExpiresAt"] and not s["firstMergeAccepted"] and not s["chargeDue"]
    conn = mod.get_db()
    conn.execute("UPDATE trial_grants SET expires_at=datetime('now','-1 minute')")
    conn.commit(); conn.close()
    s = c.get("/api/v1/billing/first-merge/status", params=Q).json()
    assert not s["firstMergeAccepted"] and s["chargeDue"]

def test_aceite_com_trial_mantem_trial_expires(env):
    mod, c = env
    c.post("/api/v1/trial/start", json={"deviceId": DEV, "userUid": "u1"})
    a = c.post("/api/v1/billing/first-merge/accept", json=BODY).json()
    assert a["trialExpiresAt"] and a["chargeDue"]

def test_identidade_isolada_e_validacao(env):
    mod, c = env
    c.post("/api/v1/billing/first-merge/accept", json=BODY)
    o = c.get("/api/v1/billing/first-merge/status", params={"deviceId": "outro-device-999", "userUid": "u2"}).json()
    assert not o["firstMergeAccepted"]
    assert c.post("/api/v1/billing/first-merge/accept", json={"deviceId": "x"}).status_code == 400

def test_migracao_idempotente(env):
    mod, c = env
    mod.init_db(); mod.init_db()

def test_rate_limit(env):
    mod, c = env
    codes = [c.get("/api/v1/billing/first-merge/status", params=Q).status_code for _ in range(32)]
    assert 429 in codes
