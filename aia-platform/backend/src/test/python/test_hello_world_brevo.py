#!/usr/bin/env python3
"""Hello-world test email via Brevo SMTP.

Credentials are read from the environment only — nothing is committed.
Export them first, e.g.:

    $env:SMTP_USERNAME = "your-smtp-login@smtp-brevo.com"
    $env:SMTP_PASSWORD = "your-smtp-key"
    $env:MAIL_TEST_TO  = "you@example.com"
    python test_hello_world_brevo.py
"""
import os
import smtplib
import sys
from email.mime.text import MIMEText

SMTP_HOST = os.getenv("SMTP_HOST", "smtp-relay.brevo.com")
SMTP_PORT = int(os.getenv("SMTP_PORT", "587"))
SMTP_USER = os.getenv("SMTP_USERNAME", "")
SMTP_PASS = os.getenv("SMTP_PASSWORD", "")
FROM = os.getenv("MAIL_FROM", "no-reply@acadelys.local")
TO = os.getenv("MAIL_TEST_TO", "")

if not SMTP_USER or not SMTP_PASS:
    print("ERROR: SMTP_USERNAME and SMTP_PASSWORD environment variables are required.")
    sys.exit(1)

if not TO:
    print("ERROR: MAIL_TEST_TO environment variable (recipient) is required.")
    sys.exit(1)

msg = MIMEText("Hello world — Brevo SMTP test from the AIA app.")
msg["Subject"] = "Hello World — AIA Brevo SMTP Test"
msg["From"] = FROM
msg["To"] = TO

with smtplib.SMTP(SMTP_HOST, SMTP_PORT) as s:
    s.starttls()
    s.login(SMTP_USER, SMTP_PASS)
    s.sendmail(FROM, [TO], msg.as_string())
    print(f"Hello world email sent to {TO}")
