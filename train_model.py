"""
train_model.py
Entraîne un modèle XGBoost de prédiction no-show,
évalue ses performances et sauvegarde model.pkl + feature_names.json
"""

import pandas as pd
import numpy as np
import json
import pickle

from sklearn.model_selection import train_test_split, StratifiedKFold, cross_val_score
from sklearn.preprocessing   import StandardScaler
from sklearn.metrics         import (classification_report, confusion_matrix,
                                     roc_auc_score, accuracy_score)
from xgboost import XGBClassifier
import matplotlib
matplotlib.use("Agg")          # pas besoin de display
import matplotlib.pyplot as plt

# ── 1. Charger les données ───────────────────────────────────────
df = pd.read_csv("bookings_data.csv")
print(f"Données chargées : {df.shape}")

FEATURES = [
    "total_bookings",
    "cancelled_bookings",
    "cancellation_rate",
    "hours_until_dep",
    "ticket_price",
    "bus_occupancy",
    "is_new_user",
]
TARGET = "no_show"

X = df[FEATURES]
y = df[TARGET]

print(f"Classe 0 (présent)   : {(y == 0).sum()} ({(y == 0).mean():.1%})")
print(f"Classe 1 (no-show)   : {(y == 1).sum()} ({(y == 1).mean():.1%})")

# ── 2. Split train / test ────────────────────────────────────────
X_train, X_test, y_train, y_test = train_test_split(
    X, y, test_size=0.20, random_state=42, stratify=y
)

# ── 3. Entraînement XGBoost ──────────────────────────────────────
# scale_pos_weight équilibre classes déséquilibrées
scale = (y_train == 0).sum() / (y_train == 1).sum()

model = XGBClassifier(
    n_estimators      = 300,
    max_depth         = 5,
    learning_rate     = 0.05,
    subsample         = 0.8,
    colsample_bytree  = 0.8,
    scale_pos_weight  = scale,
    use_label_encoder = False,
    eval_metric       = "logloss",
    random_state      = 42,
    n_jobs            = -1,
)

model.fit(
    X_train, y_train,
    eval_set              = [(X_test, y_test)],
    verbose               = 50,
)

# ── 4. Évaluation ────────────────────────────────────────────────
y_pred      = model.predict(X_test)
y_pred_prob = model.predict_proba(X_test)[:, 1]

print("\n=== Rapport de classification ===")
print(classification_report(y_test, y_pred, target_names=["Présent", "No-show"]))

auc = roc_auc_score(y_test, y_pred_prob)
acc = accuracy_score(y_test, y_pred)
print(f"AUC-ROC  : {auc:.4f}")
print(f"Accuracy : {acc:.4f}")

# Cross-validation 5 folds
cv = StratifiedKFold(n_splits=5, shuffle=True, random_state=42)
cv_auc = cross_val_score(model, X, y, cv=cv, scoring="roc_auc")
print(f"\nCV AUC (5-fold) : {cv_auc.mean():.4f} ± {cv_auc.std():.4f}")

# Confusion matrix
cm = confusion_matrix(y_test, y_pred)
print(f"\nMatrice de confusion :\n{cm}")

# ── 5. Feature importance ────────────────────────────────────────
importances = model.feature_importances_
feat_imp = pd.Series(importances, index=FEATURES).sort_values(ascending=False)
print(f"\nImportance des features :\n{feat_imp.round(4)}")

# Graphique importance
fig, ax = plt.subplots(figsize=(8, 5))
feat_imp.plot(kind="barh", ax=ax, color="#4f46e5")
ax.set_title("XGBoost — Feature Importance (PI Transport No-Show Model)")
ax.set_xlabel("Importance")
ax.invert_yaxis()
plt.tight_layout()
plt.savefig("feature_importance.png", dpi=150)
print("📊  feature_importance.png sauvegardé")

# ── 6. Sauvegarder le modèle + metadata ─────────────────────────
with open("model.pkl", "wb") as f:
    pickle.dump(model, f)

metadata = {
    "features":      FEATURES,
    "model_type":    "XGBoostClassifier",
    "n_estimators":  300,
    "auc_roc":       round(auc, 4),
    "accuracy":      round(acc, 4),
    "cv_auc_mean":   round(float(cv_auc.mean()), 4),
    "cv_auc_std":    round(float(cv_auc.std()), 4),
    "trained_on":    len(X_train),
    "threshold":     0.5,
}

with open("model_metadata.json", "w") as f:
    json.dump(metadata, f, indent=2)

print("\n✅  model.pkl sauvegardé")
print("✅  model_metadata.json sauvegardé")
print(f"\nRésumé : AUC = {auc:.3f} | Accuracy = {acc:.3f}")