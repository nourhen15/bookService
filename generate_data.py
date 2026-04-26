"""
generate_data.py
Génère 5000 réservations synthétiques réalistes pour entraîner
le modèle de prédiction no-show de PI Transport.
"""

import pandas as pd
import numpy as np
from datetime import datetime, timedelta
import random

random.seed(42)
np.random.seed(42)

N = 5000

# ── Profils utilisateurs ─────────────────────────────────────────
# Chaque "user" a un profil stable (cancellation_rate, nb_bookings passés)
n_users = 800
users = []
for i in range(n_users):
    nb = np.random.randint(1, 40)
    profile = random.choices(
        ["fiable", "moyen", "risque"],
        weights=[0.55, 0.30, 0.15]
    )[0]
    if profile == "fiable":
        cancel_rate = np.random.beta(1, 15)          # ~0–10%
    elif profile == "moyen":
        cancel_rate = np.random.beta(3, 7)           # ~10–50%
    else:
        cancel_rate = np.random.beta(6, 4)           # ~40–90%
    users.append({
        "user_id": i,
        "total_bookings": nb,
        "cancellation_rate": round(cancel_rate, 3),
        "profile": profile
    })

users_df = pd.DataFrame(users)

# ── Génération des réservations ──────────────────────────────────
rows = []
for _ in range(N):
    user = users_df.sample(1).iloc[0]

    # Features
    total_bookings      = int(user["total_bookings"])
    cancellation_rate   = float(user["cancellation_rate"])
    cancelled_bookings  = int(round(cancellation_rate * total_bookings))
    profile             = user["profile"]

    # Heure avant départ (2h → 240h)
    hours_until_dep = np.random.choice(
        np.concatenate([
            np.random.randint(2, 24, 30),    # last-minute
            np.random.randint(24, 72, 40),   # normal
            np.random.randint(72, 240, 30),  # très à l'avance
        ])
    )

    # Prix billet (5–120 TND, distribution réaliste)
    ticket_price = round(np.random.lognormal(mean=3.2, sigma=0.6), 2)
    ticket_price = max(5.0, min(120.0, ticket_price))

    # Occupation du bus (20–100%)
    bus_occupancy = np.random.randint(20, 101)

    # Nouveau user ?
    is_new_user = 1 if total_bookings <= 2 else 0

    # ── Calcul probabilité no-show (logique métier + bruit) ──────
    base_prob = 0.10

    # Historique annulations
    base_prob += cancellation_rate * 0.50

    # Délai de réservation
    if hours_until_dep > 168:
        base_prob += 0.18
    elif hours_until_dep > 72:
        base_prob += 0.08
    elif hours_until_dep < 12:
        base_prob -= 0.05   # last-minute = plus engagé

    # Prix bas = moins engagé financièrement
    if ticket_price < 15:
        base_prob += 0.18
    elif ticket_price < 30:
        base_prob += 0.08
    elif ticket_price > 70:
        base_prob -= 0.08

    # Nouveau utilisateur
    if is_new_user:
        base_prob += 0.12

    # Bus quasi-plein = pression sociale de respecter
    if bus_occupancy >= 85:
        base_prob -= 0.05

    # Bruit aléatoire réaliste
    base_prob += np.random.normal(0, 0.06)
    base_prob = max(0.02, min(0.95, base_prob))

    # Label binaire
    no_show = int(np.random.random() < base_prob)

    rows.append({
        "total_bookings":     total_bookings,
        "cancelled_bookings": cancelled_bookings,
        "cancellation_rate":  cancellation_rate,
        "hours_until_dep":    hours_until_dep,
        "ticket_price":       ticket_price,
        "bus_occupancy":      bus_occupancy,
        "is_new_user":        is_new_user,
        "no_show":            no_show          # TARGET
    })

df = pd.DataFrame(rows)

# Stats rapides
print("=== Dataset généré ===")
print(f"Total lignes      : {len(df)}")
print(f"No-show rate      : {df['no_show'].mean():.1%}")
print(f"Features          : {list(df.columns[:-1])}")
print(df.describe().round(2))

df.to_csv("bookings_data.csv", index=False)
print("\n✅  bookings_data.csv sauvegardé")