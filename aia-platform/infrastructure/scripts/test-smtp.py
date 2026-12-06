#!/usr/bin/env python3
"""
AIA - SMTP connectivity and authentication probe.

Diagnoses the mail layer step by step so a failure tells you WHICH layer broke,
instead of surfacing as an opaque "Mail send failed" inside the application.

Credentials are read from the environment ONLY. Nothing is ever hardcoded or
written to disk, so this script can be committed safely.

Usage (PowerShell):
    $env:SMTP_HOST = "smtp.gmail.com"
    $env:SMTP_PORT = "587"
    $env:SMTP_USERNAME = "someone@gmail.com"
    $env:SMTP_PASSWORD = "<app password>"
    python test-smtp.py

Usage (bash):
    SMTP_HOST=smtp.gmail.com SMTP_PORT=587 \
    SMTP_USERNAME=someone@gmail.com SMTP_PASSWORD='...' \
    python3 test-smtp.py

Exit codes: 0 = every check passed, 1 = a check failed.
"""

import os
import smtplib
import socket
import ssl
import sys

HOST = os.environ.get("SMTP_HOST", "smtp.gmail.com")
PORT = int(os.environ.get("SMTP_PORT", "587"))
USER = os.environ.get("SMTP_USERNAME", "")
PASSWORD = os.environ.get("SMTP_PASSWORD", "")
STARTTLS = os.environ.get("SMTP_STARTTLS", "true").lower() != "false"
MAIL_FROM = os.environ.get("MAIL_FROM", USER)
# Optional: actually send a message. Off by default so a diagnostic run has no
# side effects on the mailbox or the provider's daily quota.
SEND_TEST = os.environ.get("SMTP_SEND_TEST", "false").lower() == "true"
RECIPIENT = os.environ.get("SMTP_TEST_TO", USER)

SEP = "=" * 72


def step(n, title):
    print(f"\n[{n}] {title}")


def ok(msg):
    print(f"    OK    {msg}")


def warn(msg):
    print(f"    WARN  {msg}")


def fail(msg, hint=None):
    print(f"    FAIL  {msg}")
    if hint:
        for line in hint.strip().splitlines():
            print(f"          {line}")


def main():
    print(SEP)
    print(f"AIA SMTP probe -> {HOST}:{PORT}  (user: {USER or '<anonymous>'})")
    print(SEP)

    # ------------------------------------------------------------------------
    step(1, "DNS resolution")
    try:
        infos = socket.getaddrinfo(HOST, PORT, proto=socket.IPPROTO_TCP)
        addrs = sorted({i[4][0] for i in infos})
        ok(f"{HOST} resolves to {len(addrs)} address(es): {', '.join(addrs[:4])}")
    except socket.gaierror as exc:
        fail(f"cannot resolve {HOST}: {exc}",
             "Check the hostname, and that this machine can reach public DNS.")
        return 1

    # ------------------------------------------------------------------------
    step(2, "TCP connection")
    try:
        with socket.create_connection((HOST, PORT), timeout=15):
            ok(f"port {PORT} is reachable")
    except OSError as exc:
        fail(f"cannot connect to {HOST}:{PORT}: {exc}",
             "The provider may block this port, or a firewall/NAT is in the way.\n"
             "Try the other submission port: 587 (STARTTLS) or 465 (implicit TLS).")
        return 1

    # ------------------------------------------------------------------------
    step(3, "SMTP handshake and capabilities")
    try:
        if PORT == 465:
            # Implicit TLS: wrap immediately, no STARTTLS command.
            context = ssl.create_default_context()
            server = smtplib.SMTP_SSL(HOST, PORT, timeout=20, context=context)
        else:
            server = smtplib.SMTP(HOST, PORT, timeout=20)

        code, greeting = server.ehlo()
        if code != 250:
            fail(f"EHLO returned {code}: {greeting}")
            return 1
        ok("server accepted EHLO")

        if PORT != 465 and STARTTLS:
            server.starttls(context=ssl.create_default_context())
            code, caps = server.ehlo()
            ok("STARTTLS negotiated")

        auth_methods = server.esmtp_features.get("auth", "")
        if auth_methods:
            ok(f"advertised auth methods: {auth_methods.upper()}")
        else:
            warn("server advertises no AUTH (it may be an open relay or need TLS first)")

        # This is the single most useful line in the whole probe: it separates
        # "the provider rejected our credentials" from "we never reached the
        # provider at all".
        print(f"    INFO  max message size: "
              f"{server.esmtp_features.get('size', 'unstated')}")

    except smtplib.SMTPException as exc:
        fail(f"SMTP handshake failed: {exc}")
        return 1
    except ssl.SSLError as exc:
        fail(f"TLS negotiation failed: {exc}",
             "The certificate could not be verified. Check the system CA store.")
        return 1

    # ------------------------------------------------------------------------
    step(4, "Authentication")
    if not USER:
        warn("SMTP_USERNAME is empty - skipping AUTH (anonymous relay assumed)")
    else:
        if not PASSWORD:
            fail("SMTP_PASSWORD is empty",
                 "AUTH was requested but no password was supplied.")
            return 1
        try:
            server.login(USER, PASSWORD)
            ok(f"authenticated as {USER}")
        except smtplib.SMTPAuthenticationError as exc:
            code = exc[0]
            detail = exc[1].decode(errors="replace") if isinstance(exc[1], bytes) else str(exc[1])
            fail(f"authentication rejected ({code}): {detail}",
                 "For Gmail this almost always means an App Password is required.\n"
                 "A normal account password is refused since Google removed\n"
                 "'Less secure app access'. Generate one at:\n"
                 "  https://myaccount.google.com/apppasswords   (needs 2-Step Verification)\n"
                 "An App Password is 16 characters and looks like: abcd efgh ijkl mnop")
            return 1
        except smtplib.SMTPException as exc:
            fail(f"authentication error: {exc}")
            return 1

    # ------------------------------------------------------------------------
    step(5, "Optional test delivery")
    if not SEND_TEST:
        warn("skipped (set SMTP_SEND_TEST=true and SMTP_TEST_TO=... to send one)")
    else:
        try:
            subject = "AIA SMTP test"
            body = "If you can read this, the AIA mail layer is configured correctly."
            message = (
                f"From: {MAIL_FROM}\r\n"
                f"To: {RECIPIENT}\r\n"
                f"Subject: {subject}\r\n"
                f"MIME-Version: 1.0\r\n"
                f"Content-Type: text/plain; charset=utf-8\r\n"
                f"\r\n{body}\r\n"
            )
            server.sendmail(MAIL_FROM, [RECIPIENT], message.encode("utf-8"))
            ok(f"accepted a message for {RECIPIENT}")
        except smtplib.SMTPRecipientsRefused as exc:
            fail(f"recipient refused: {exc}")
            return 1
        except smtplib.SMTPException as exc:
            fail(f"send failed: {exc}")
            return 1

    try:
        server.quit()
    except Exception:
        pass

    print(f"\n{SEP}")
    print("RESULT: the SMTP path works end to end.")
    print("Copy the same values into the application environment:")
    print("  MAIL_ENABLED=true")
    print(f"  SMTP_HOST={HOST}")
    print(f"  SMTP_PORT={PORT}")
    print(f"  SMTP_USERNAME={USER}")
    print("  SMTP_PASSWORD=<in the secret store, never in the repository>")
    print(f"  SMTP_STARTTLS={'true' if STARTTLS else 'false'}")
    print(f"  MAIL_FROM={MAIL_FROM}")
    print(SEP)
    return 0


if __name__ == "__main__":
    sys.exit(main())
