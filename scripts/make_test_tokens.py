#!/usr/bin/env python3
"""Create the five test tokens of LAB 9, Problem 2, Question 7 (team decision 14).

If the team already has its shared token script, use that one: this file is only a local copy of the same idea.

Setup (once):   pip install pyjwt cryptography
Usage:          python3 scripts/make_test_tokens.py --private-key jwt-private.pem
Output:         tokens/customer.jwt, admin.jwt, expired.jwt, bad-signature.jwt, wrong-audience.jwt
                (the 'tokens' folder is ignored by .gitignore)

The private key is the one of the Auth service, given to you by the team for the tests only.
The 'bad signature' token is signed with a throw-away key generated here.
"""
import argparse
import time
import uuid
from pathlib import Path

import jwt
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa

ALL_AUDIENCES = ["api-gateway", "auth-service", "catalog-service", "inventory-service",
                 "orders-service", "payments-service", "shipping-service"]


def claims(role, sub, audience, exp_in):
    now = int(time.time())
    return {
        "sub": str(sub),                 # always a string (decision 2)
        "email": f"{role.lower()}@example.com",
        "role": role,
        "iss": "auth-service",
        "aud": audience,
        "iat": now,
        "exp": now + exp_in,
        "jti": str(uuid.uuid4()),
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--private-key", required=True, help="PEM private key of Auth (RS256)")
    ap.add_argument("--out", default="tokens", help="output folder")
    ap.add_argument("--customer-id", default="user-customer-1")
    ap.add_argument("--admin-id", default="user-admin-1")
    args = ap.parse_args()

    key = Path(args.private_key).read_text()
    other = rsa.generate_private_key(public_exponent=65537, key_size=2048).private_bytes(
        serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()).decode()

    tokens = {
        "customer": jwt.encode(claims("CUSTOMER", args.customer_id, ALL_AUDIENCES, 3600), key, algorithm="RS256"),
        "admin": jwt.encode(claims("ADMIN", args.admin_id, ALL_AUDIENCES, 3600), key, algorithm="RS256"),
        "expired": jwt.encode(claims("CUSTOMER", args.customer_id, ALL_AUDIENCES, -3600), key, algorithm="RS256"),
        "bad-signature": jwt.encode(claims("ADMIN", args.admin_id, ALL_AUDIENCES, 3600), other, algorithm="RS256"),
        "wrong-audience": jwt.encode(claims("ADMIN", args.admin_id, ["orders-service"], 3600), key, algorithm="RS256"),
    }

    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    for name, token in tokens.items():
        (out / f"{name}.jwt").write_text(token)
        print(f"{out / (name + '.jwt')}")


if __name__ == "__main__":
    main()
