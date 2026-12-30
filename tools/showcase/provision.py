#!/usr/bin/env python3
"""Sets up the UI showcase's accounts and source on the local Worker that
tools/integration/local-server.sh starts. Local and CI use only, never production.

    provision.py accounts        --server URL --credentials FILE
    provision.py add-source      --server URL --credentials FILE --name NAME --url URL [--user zumra]
    provision.py approve-pairing --server URL --credentials FILE --code CODE --user zumra
    provision.py password        --credentials FILE --user zumra

`accounts` creates the administrator (yigit, with the bootstrap token from
$ZUMROS_IT_BOOTSTRAP_TOKEN) and a user (zumra), each with a random password made here,
and keeps the passwords and the administrator's token in FILE, readable only by its owner.
The passwords are alphanumeric, so `adb shell input text` can type them. `add-source`
adds a playlist to one account, signed in as that account. `approve-pairing` approves the code a
TV shows for an account, as the panel's Cihazlar page does (TV eşleştir). `password` prints one
password, for the capture script to type; nothing else prints one.

Passwords never leave this machine: the server gets a PBKDF2 key made with a fresh salt
(docs/api.md section 2.2), as the app and the panel send it.
"""
import argparse
import base64
import hashlib
import json
import os
import secrets
import string
import sys
import urllib.error
import urllib.request

ITERATIONS = 600_000
DEVICE = {"name": "UI showcase host", "platform": "android-phone", "appVersion": "showcase"}


def call(server, method, path, body=None, token=None, expect=(200,)):
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(f"{server}/api/v1{path}", data=data, method=method)
    request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            status, text = response.status, response.read().decode()
    except urllib.error.HTTPError as error:
        status, text = error.code, error.read().decode()
    if status not in expect:
        # The body names the error code; it never holds a password or a token.
        sys.exit(f"{method} {path}: HTTP {status} {text[:300]}")
    return json.loads(text) if text else {}


def password_setup(password):
    salt = secrets.token_bytes(16)
    key = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, ITERATIONS, 32)
    return {
        "salt": base64.b64encode(salt).decode(),
        "iterations": ITERATIONS,
        "authKey": base64.b64encode(key).decode(),
    }


def auth_key(server, username, password):
    kdf = call(server, "POST", "/auth/prelogin", {"username": username})["kdf"]
    salt = base64.b64decode(kdf["salt"])
    key = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, kdf["iterations"], 32)
    return base64.b64encode(key).decode()


def new_password():
    alphabet = string.ascii_letters + string.digits
    return "".join(secrets.choice(alphabet) for _ in range(20))


def mask(value):
    if os.environ.get("GITHUB_ACTIONS") == "true":
        print(f"::add-mask::{value}", flush=True)


def accounts(args):
    bootstrap = os.environ.get("ZUMROS_IT_BOOTSTRAP_TOKEN")
    if not bootstrap:
        sys.exit("ZUMROS_IT_BOOTSTRAP_TOKEN is not set")
    passwords = {"yigit": new_password(), "zumra": new_password()}
    for value in passwords.values():
        mask(value)

    call(
        args.server, "POST", "/setup",
        {"bootstrapToken": bootstrap, "username": "yigit", "displayName": "Yiğit",
         "password": password_setup(passwords["yigit"])},
        expect=(201,),
    )
    login = call(
        args.server, "POST", "/auth/login",
        {"username": "yigit", "authKey": auth_key(args.server, "yigit", passwords["yigit"]),
         "client": "android", "device": DEVICE},
    )
    token = login["token"]
    mask(token)
    created = call(
        args.server, "POST", "/admin/users",
        {"username": "zumra", "displayName": "Zümra", "role": "user"},
        token=token, expect=(201,),
    )
    call(
        args.server, "POST", "/auth/accept-invite",
        {"code": created["invite"]["code"], "password": password_setup(passwords["zumra"])},
    )

    old_umask = os.umask(0o077)
    try:
        with open(args.credentials, "w") as out:
            json.dump({"passwords": passwords, "adminToken": token}, out)
    finally:
        os.umask(old_umask)
    print("Accounts ready: yigit (administrator) and zumra (user)")


def add_source(args):
    """Adds the source to the given account: a source belongs to one account only."""
    with open(args.credentials) as file:
        secret = json.load(file)["passwords"][args.user]
    login = call(
        args.server, "POST", "/auth/login",
        {"username": args.user, "authKey": auth_key(args.server, args.user, secret), "client": "android", "device": DEVICE},
    )
    mask(login["token"])
    call(
        args.server, "POST", "/me/sources",
        {"name": args.name, "kind": "m3u", "m3u": {"url": args.url}},
        token=login["token"], expect=(201,),
    )
    print(f"Source added for {args.user}")


def approve_pairing(args):
    with open(args.credentials) as file:
        token = json.load(file)["adminToken"]
    users = call(args.server, "GET", "/admin/users", token=token)["users"]
    user = next((entry for entry in users if entry["username"] == args.user), None)
    if user is None:
        sys.exit(f"no account named {args.user}")
    approved = call(
        args.server, "POST", "/admin/pairings",
        {"code": args.code, "userId": user["id"]},
        token=token,
    )
    print(f"Pairing approved: a device of the kind {approved['device']['platform']} for {approved['user']['username']}")


def password(args):
    with open(args.credentials) as file:
        print(json.load(file)["passwords"][args.user])


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("accounts", "add-source", "approve-pairing"):
        command = commands.add_parser(name)
        command.add_argument("--server", required=True)
        command.add_argument("--credentials", required=True)
        if name == "add-source":
            command.add_argument("--name", required=True)
            command.add_argument("--url", required=True)
            command.add_argument("--user", default="zumra")
        if name == "approve-pairing":
            command.add_argument("--code", required=True)
            command.add_argument("--user", required=True)
    command = commands.add_parser("password")
    command.add_argument("--credentials", required=True)
    command.add_argument("--user", required=True)
    args = parser.parse_args()
    commands_by_name = {
        "accounts": accounts,
        "add-source": add_source,
        "approve-pairing": approve_pairing,
        "password": password,
    }
    commands_by_name[args.command](args)


if __name__ == "__main__":
    main()
