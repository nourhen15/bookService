"""
app.py
API Flask qui expose le modèle XGBoost entraîné.
Spring Boot l'appelle pour obtenir le score de no-show.

Endpoints:
  POST /predict       → score no-show pour une réservation
  GET  /health        → statut du service
  GET  /model-info    → métadonnées du modèle
"""

from flask import Flask, request, jsonify
import pickle
import json
import numpy as np
import os

app = Flask(__name__)

# ── Charger le modèle au démarrage ──────────────────────────────
MODEL_PATH    = os.getenv("MODEL_PATH", "model.pkl")
METADATA_PATH = os.getenv("METADATA_PATH", "model_metadata.json")

with open(MODEL_PATH, "rb") as f:
    model = pickle.load(f)

with open(METADATA_PATH) as f:
    metadata = json.load(f)

FEATURES = metadata["features"]
print(f"✅ Modèle chargé — features : {FEATURES}")
print(f"   AUC-ROC : {metadata['auc_roc']} | Accuracy : {metadata['accuracy']}")


# ── /predict ────────────────────────────────────────────────────
@app.route("/predict", methods=["POST"])
def predict():
    """
    Body JSON attendu depuis Spring Boot :
    {
      "total_bookings":     12,
      "cancelled_bookings": 3,
      "cancellation_rate":  0.25,
      "hours_until_dep":    48,
      "ticket_price":       25.0,
      "bus_occupancy":      72,
      "is_new_user":        0
    }

    Réponse :
    {
      "no_show_score":    0.73,          // probabilité 0-1
      "risk_level":       "HIGH",        // LOW / MEDIUM / HIGH
      "no_show_flag":     true,          // seuil 0.50
      "confidence":       "high",        // confiance du modèle
      "model_version":    "xgboost-v1"
    }
    """
    data = request.get_json(force=True)

    # Validation des features
    missing = [f for f in FEATURES if f not in data]
    if missing:
        return jsonify({"error": f"Champs manquants : {missing}"}), 400

    # Construire le vecteur dans le bon ordre
    X = np.array([[data[f] for f in FEATURES]], dtype=float)

    # Prédiction
    proba     = float(model.predict_proba(X)[0][1])
    no_show   = bool(proba >= metadata.get("threshold", 0.5))

    # Risk level
    if proba >= 0.60:
        risk = "HIGH"
    elif proba >= 0.30:
        risk = "MEDIUM"
    else:
        risk = "LOW"

    # Confiance du modèle (distance au seuil 0.5)
    distance = abs(proba - 0.5)
    if distance > 0.30:
        confidence = "high"
    elif distance > 0.15:
        confidence = "medium"
    else:
        confidence = "low"

    return jsonify({
        "no_show_score":  round(proba, 4),
        "risk_level":     risk,
        "no_show_flag":   no_show,
        "confidence":     confidence,
        "model_version":  "xgboost-v1",
        "features_used":  FEATURES,
    })


# ── /health ─────────────────────────────────────────────────────
@app.route("/health", methods=["GET"])
def health():
    return jsonify({
        "status":  "ok",
        "model":   "xgboost-v1",
        "features": len(FEATURES),
    })


# ── /model-info ─────────────────────────────────────────────────
@app.route("/model-info", methods=["GET"])
def model_info():
    return jsonify(metadata)


# ── Main ─────────────────────────────────────────────────────────
if __name__ == "__main__":
    port = int(os.getenv("PORT", 5001))
    print(f"🚀  ML Service démarré sur http://localhost:{port}")
    app.run(host="0.0.0.0", port=port, debug=False)