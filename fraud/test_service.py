from fastapi.testclient import TestClient

from service import app, load

client = TestClient(app)


def features(**changes):
    base = {name: 0.0 for name in load()[0]["features"]}
    return base | {"amount": 4.8, "drains_account": 0.05} | changes


def score(f):
    return client.post("/score", json={"features": f, "champion": "logistic", "challenger": "boosted"})


def test_an_obvious_takeover_scores_far_higher_and_says_why():
    ordinary = score(features()).json()["champion"]
    takeover = score(features(amount=6.3, above_usual=1.2, drains_account=0.95, new_payee=1, burst=1.4,
                              night=1, young_payee=1)).json()
    assert ordinary["score"] < ordinary["threshold"]
    assert takeover["champion"]["score"] > takeover["champion"]["threshold"]
    assert takeover["champion"]["reasons"]
    assert takeover["challenger"]["model"] == "boosted"


def test_wrong_features_are_refused():
    assert score({"amount": 1.0}).status_code == 422
