#!/usr/bin/env python3
"""
Simple Brevo SMTP test script.
Uses the endpoint configured in the app (smtp-relay.brevo.com:587).
The SMTP key must be provided via environment (SMTP_PASSWORD) —
it is NOT stored in this file.
Recipient: set MAIL_TEST_TO. Account: set SMTP_USERNAME.
"""
import os, smtplib
from email.mime.text import MIMEText

SMTP_HOST = os.getenv("SMTP_HOST", "smtp-relay.brevo.com")
SMTP_PORT = int(os.getenv("SMTP_PORT", "587"))
SMTP_USER = os.getenv("SMTP_USERNAME", "")
SMTP_PASS = os.getenv("SMTP_PASSWORD", "")  # set externally; never committed
FROM = os.getenv("MAIL_FROM", "no-reply@acadelys.local")
TO = os.getenv("MAIL_TEST_TO", "")

if not SMTP_USER or not SMTP_PASS:
    print("ERROR: SMTP_USERNAME and SMTP_PASSWORD environment variables are required.")
    exit(1)

if not TO:
    print("ERROR: MAIL_TEST_TO environment variable (recipient) is required.")
    exit(1)

msg = MIMEText("AIA Brevo SMTP test — endpoint configured, no secret stored in source.")
msg["Subject"] = "AIA Brevo SMTP Test"
msg["From"] = FROM
msg["To"] = TO

try:
    with smtplib.SMTP(SMTP_HOST, SMTP_PORT) as server:
        server.starttls()
        server.login(SMTP_USER, SMTP_PASS)
        server.sendmail(FROM, [TO], msg.as_string())
    print(f"SUCCESS: Test email sent to {TO} via {SMTP_HOST}:{SMTP_PORT}")
except Exception as e:
    print(f"FAILED: {e}")
