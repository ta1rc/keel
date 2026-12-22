"""Scores a payment with the champion model, and in the shadow with the challenger."""

from functools import lru_cache
from pathlib import Path

import joblib
import numpy as np
import shap
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel

WHY = {
    "amount": "large amount",
    "above_usual": "well above this sender's usual amount",
    "drains_account": "takes most of the available balance",
    "new_payee": "first completed payment to this recipient",
    "burst": "several payments within the hour",
    "night": "sent between midnight and 5am",
    "payee_fan_in": "recipient is collecting from many senders today",
    "payee_pass_through": "recipient forwards money as soon as it arrives",
    "young_payee": "recipient account is less than a week old",
}

app = FastAPI(title="Keel fraud service")


class Request(BaseModel):
    features: dict[str, float]
    champion: str
    challenger: str


@lru_cache
def load():
    bundle = joblib.load(Path(__file__).with_name("models.joblib"))
    return bundle, shap.TreeExplainer(bundle["boosted"])


def score(name: str, row: np.ndarray, explain: bool) -> dict:
    bundle, explainer = load()
    scaled = bundle["scaler"].transform(row) if name == "logistic" else row
    probability = float(bundle[name].predict_proba(scaled)[0, 1])
    threshold = bundle["thresholds"][name]
    reasons = []
    # Explaining costs far more than scoring, and only a held payment has someone to explain it to.
    if explain and probability >= threshold:
        if name == "logistic":
            parts = bundle[name].coef_[0] * scaled[0]  # exact: the log-odds are the sum of these
        else:
            parts = np.asarray(explainer.shap_values(row)).reshape(-1)  # SHAP values, also in log-odds
        top = sorted(zip(parts, bundle["features"]), reverse=True)[:3]
        reasons = [{"feature": f, "why": WHY[f], "weight": round(float(w), 3)} for w, f in top if w > 0.25]
    return {"model": name, "score": probability, "threshold": threshold, "reasons": reasons}


@app.post("/score")
def both(request: Request):
    bundle, _ = load()
    names = bundle["features"]
    if set(request.features) != set(names):
        raise HTTPException(422, "features do not match the ones the models were trained on")
    if {request.champion, request.challenger} - set(bundle["thresholds"]):
        raise HTTPException(422, "unknown model")
    row = np.array([[request.features[n] for n in names]])
    return {"champion": score(request.champion, row, True), "challenger": score(request.challenger, row, False)}


@app.get("/health")
def health():
    load()
    return {"status": "ok"}
