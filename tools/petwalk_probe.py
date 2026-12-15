#!/usr/bin/env python3
"""petWALK protocol probe (READ-ONLY) - captures what a petWALK.control module and the petWALK cloud send.

It never changes anything on the door: it only issues GET requests, the WebSocket "DeviceInfo" and
"RFIDTagList" queries, and listens for pushed messages.

Usage:
  python3 tools/petwalk_probe.py --host 192.168.1.50                       # local only, listen 120 s
  python3 tools/petwalk_probe.py --host 192.168.1.50 --listen 300 --cloud-user me@example.com

While it listens, do things you want to capture: open/close the door in the app, let a pet pass in and out,
change a setting (e.g. open time). Everything is written to a capture directory.

The capture contains personal data (pet names, serial number, IP address). Review it before sharing.
Passwords and tokens are never written to disk.

Requires: Python >= 3.9; the 'websockets' package (>= 12) for the WebSocket part.
"""
from __future__ import annotations

import argparse
import base64
import getpass
import hashlib
import hmac
import json
import os
import secrets
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone

# ---------------------------------------------------------------- constants (same as the binding)
REST_PORT = 8080
WS_PORT = 1234
REGION = "eu-west-1"
USER_POOL_ID = "eu-west-1_NaHCncUdX"
CLIENT_ID = "2qht0pl3vufdq8dmah5crv2e0o"
CLOUD_URL = "https://caln02rdoj.execute-api.eu-west-1.amazonaws.com/Master/"
CLIENT_VERSION = "1.5.4"

N_HEX = (
    "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD"
    "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED"
    "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F"
    "83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B"
    "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510"
    "15728E5A8AAAC42DAD33170D04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7"
    "ABF5AE8CDB0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A0864D87602733EC86A64521F2B18177B200C"
    "BBE117577A615D6C770988C0BAD946E208E24FA074E5AB3143DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF"
)
N = int(N_HEX, 16)
G = 2
DAYS = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]


class Capture:
    def __init__(self, directory: str):
        self.directory = directory
        os.makedirs(directory, exist_ok=True)
        self.log = open(os.path.join(directory, "events.jsonl"), "a", encoding="utf-8")

    def save(self, name: str, data) -> None:
        path = os.path.join(self.directory, name)
        with open(path, "w", encoding="utf-8") as f:
            if isinstance(data, (dict, list)):
                json.dump(data, f, indent=2, ensure_ascii=False)
            else:
                f.write(str(data))
        print(f"  saved {path}")

    def event(self, source: str, payload) -> None:
        entry = {"t": datetime.now(timezone.utc).isoformat(timespec="milliseconds"), "src": source, "data": payload}
        self.log.write(json.dumps(entry, ensure_ascii=False) + "\n")
        self.log.flush()


# ---------------------------------------------------------------- local REST
def probe_rest(host: str, capture: Capture) -> None:
    print(f"\n== Local REST API http://{host}:{REST_PORT}")
    for path in ("/modes", "/states"):
        url = f"http://{host}:{REST_PORT}{path}"
        try:
            with urllib.request.urlopen(url, timeout=10) as resp:
                body = resp.read().decode("utf-8", "replace")
                print(f"  GET {path} -> {resp.status} {body}")
                try:
                    capture.save(f"rest{path.replace('/', '_')}.json", json.loads(body))
                except json.JSONDecodeError:
                    capture.save(f"rest{path.replace('/', '_')}.txt", body)
        except (urllib.error.URLError, OSError) as e:
            print(f"  GET {path} failed: {e}  (is the REST API enabled in the app: Advanced Settings > REST API?)")


# ---------------------------------------------------------------- local WebSocket
def probe_websocket(host: str, listen: int, keepalive: int, capture: Capture) -> None:
    print(f"\n== Local WebSocket ws://{host}:{WS_PORT}")
    try:
        from websockets.sync.client import connect  # type: ignore
    except ImportError:
        print("  'websockets' (>= 12) not installed - skipping. Install with: pip install --user websockets")
        return
    try:
        ws = connect(f"ws://{host}:{WS_PORT}", open_timeout=10, max_size=4 * 1024 * 1024)
    except Exception as e:  # noqa: BLE001
        print(f"  connect failed: {e}")
        return
    with ws:
        version = None

        def request(function: str) -> None:
            msg = {"requests": [{"function": function, "params": []}]}
            if version:
                msg["version"] = version
            ws.send(json.dumps(msg))
            capture.event("ws-sent", msg)

        request("DeviceInfo")
        deadline = time.time() + 15
        while time.time() < deadline:
            try:
                raw = ws.recv(timeout=max(0.1, deadline - time.time()))
            except TimeoutError:
                break
            data = parse(raw)
            capture.event("ws", data)
            if isinstance(data, dict) and "responses" in data:
                for response in data["responses"]:
                    if "DeviceInfo" in response:
                        info = response["DeviceInfo"][0]
                        version = info.get("ws_version")
                        capture.save("ws_deviceinfo.json", data)
                        print(f"  DeviceInfo: device_name={info.get('device_name')} sw_version={info.get('sw_version')}"
                              f" ws_version={version} door={info.get('clb_state_door_pos')}"
                              f" flags={info.get('clb_cfg_flags')} pets={len(info.get('pets') or [])}")
                        deadline = 0
        request("RFIDTagList")
        try:
            data = parse(ws.recv(timeout=5))
            capture.event("ws", data)
            print(f"  RFIDTagList: {summarize(data)}")
        except TimeoutError:
            pass

    listen_loop(host, listen, keepalive, version, capture, connect)


def listen_loop(host: str, listen: int, keepalive: int, version, capture: Capture, connect) -> None:
    """Listens for pushed messages; reconnects if the door drops the connection. Every `keepalive` seconds a
    (read-only) DeviceInfo is requested and changed values are printed, so changes are visible even if the door
    does not push them."""
    print(f"\n  Listening {listen} s for pushed messages. Now: open/close the door in the app, let a pet pass"
          " IN and OUT, change a setting ... (Ctrl+C to stop early)")
    end = time.time() + listen
    count = 0
    reconnects = 0
    last_info: dict = {}
    try:
        while time.time() < end:
            try:
                ws = connect(f"ws://{host}:{WS_PORT}", open_timeout=10, max_size=4 * 1024 * 1024)
            except Exception as e:  # noqa: BLE001
                print(f"  [{now()}] connect failed: {e} - retrying in 30 s")
                capture.event("probe", f"connect failed: {e}")
                time.sleep(30)
                continue
            with ws:
                next_keepalive = 0.0
                try:
                    while time.time() < end:
                        if keepalive and time.time() >= next_keepalive:
                            msg = {"requests": [{"function": "DeviceInfo", "params": []}]}
                            if version:
                                msg["version"] = version
                            ws.send(json.dumps(msg))
                            capture.event("ws-sent", msg)
                            next_keepalive = time.time() + keepalive
                        try:
                            raw = ws.recv(timeout=max(0.1, min(5.0, end - time.time())))
                        except TimeoutError:
                            continue
                        data = parse(raw)
                        capture.event("ws", data)
                        info = device_info_of(data)
                        if info is not None:
                            changes = {k: v for k, v in info.items() if last_info and last_info.get(k) != v}
                            if changes:
                                print(f"  [{now()}] DeviceInfo changed: {summarize(changes)}")
                            last_info = info
                        else:
                            count += 1
                            print(f"  [{now()}] PUSH {summarize(data)}")
                except Exception as e:  # noqa: BLE001  (connection closed etc.)
                    reconnects += 1
                    print(f"  [{now()}] connection lost ({e}) - reconnecting")
                    capture.event("probe", f"connection lost: {e}")
                    time.sleep(5)
    except KeyboardInterrupt:
        print("  stopped")
    print(f"  {count} pushed messages received, {reconnects} reconnects")


def device_info_of(data):
    if isinstance(data, dict):
        for response in data.get("responses") or []:
            if isinstance(response, dict) and "DeviceInfo" in response:
                return response["DeviceInfo"][0]
    return None


def now() -> str:
    return datetime.now().strftime("%H:%M:%S")


def parse(raw):
    if isinstance(raw, bytes):
        raw = raw.decode("utf-8", "replace")
    try:
        return json.loads(raw)
    except json.JSONDecodeError:
        return raw


def summarize(data) -> str:
    text = json.dumps(data, ensure_ascii=False) if not isinstance(data, str) else data
    return text if len(text) < 300 else text[:300] + " ..."


# ---------------------------------------------------------------- cloud (Cognito SRP + REST)
def pad_hex(value: int) -> str:
    h = format(value, "x")
    if len(h) % 2:
        h = "0" + h
    elif h[0] in "89abcdef":
        h = "00" + h
    return h


def hex_hash(hex_string: str) -> str:
    return hashlib.sha256(bytes.fromhex(hex_string)).hexdigest()


def cognito(action: str, body: dict) -> dict:
    req = urllib.request.Request(
        f"https://cognito-idp.{REGION}.amazonaws.com/",
        data=json.dumps(body).encode(),
        headers={"Content-Type": "application/x-amz-json-1.1",
                 "X-Amz-Target": f"AWSCognitoIdentityProviderService.{action}"},
        method="POST")
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return json.loads(resp.read())
    except urllib.error.HTTPError as e:
        raise RuntimeError(f"{action} failed: HTTP {e.code} {e.read().decode('utf-8', 'replace')}") from None


def srp_login(username: str, password: str) -> dict:
    pool_name = USER_POOL_ID.split("_", 1)[1]
    k = int(hex_hash(pad_hex(N) + pad_hex(G)), 16)
    a = secrets.randbelow(N - 1) + 1
    big_a = pow(G, a, N)
    challenge = cognito("InitiateAuth", {
        "AuthFlow": "USER_SRP_AUTH", "ClientId": CLIENT_ID,
        "AuthParameters": {"USERNAME": username, "SRP_A": format(big_a, "x")}})
    if challenge.get("ChallengeName") != "PASSWORD_VERIFIER":
        raise RuntimeError(f"unexpected challenge {challenge.get('ChallengeName')}")
    params = challenge["ChallengeParameters"]
    user_id = params["USER_ID_FOR_SRP"]
    big_b = int(params["SRP_B"], 16)
    salt = int(params["SALT"], 16)
    u = int(hex_hash(pad_hex(big_a) + pad_hex(big_b)), 16)
    user_hash = hashlib.sha256(f"{pool_name}{user_id}:{password}".encode()).hexdigest()
    x = int(hex_hash(pad_hex(salt) + user_hash), 16)
    s = pow(big_b - k * pow(G, x, N), a + u * x, N)
    prk = hmac.new(bytes.fromhex(pad_hex(u)), bytes.fromhex(pad_hex(s)), hashlib.sha256).digest()
    key = hmac.new(prk, b"Caldera Derived Key\x01", hashlib.sha256).digest()[:16]
    now = datetime.now(timezone.utc)
    timestamp = f"{DAYS[now.weekday()]} {MONTHS[now.month - 1]} {now.day} {now:%H:%M:%S} UTC {now.year}"
    message = pool_name.encode() + user_id.encode() + base64.b64decode(params["SECRET_BLOCK"]) + timestamp.encode()
    signature = base64.b64encode(hmac.new(key, message, hashlib.sha256).digest()).decode()
    body = {"ChallengeName": "PASSWORD_VERIFIER", "ClientId": CLIENT_ID, "ChallengeResponses": {
        "USERNAME": user_id, "PASSWORD_CLAIM_SECRET_BLOCK": params["SECRET_BLOCK"],
        "PASSWORD_CLAIM_SIGNATURE": signature, "TIMESTAMP": timestamp}}
    if "Session" in challenge:
        body["Session"] = challenge["Session"]
    result = cognito("RespondToAuthChallenge", body)
    if "AuthenticationResult" not in result:
        raise RuntimeError(f"unexpected response: challenge {result.get('ChallengeName')}")
    auth = result["AuthenticationResult"]
    print(f"  login OK (token expires in {auth.get('ExpiresIn')} s,"
          f" device tracking: {'yes' if 'NewDeviceMetadata' in auth else 'no'})")
    return auth


def cloud_get(path: str, auth: dict):
    req = urllib.request.Request(CLOUD_URL + path, headers={
        "Authorization": auth["IdToken"], "UserAccess": auth["AccessToken"], "Client-Version": CLIENT_VERSION})
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return json.loads(resp.read())
    except urllib.error.HTTPError as e:
        return {"error": e.code, "body": e.read().decode("utf-8", "replace")}


def probe_cloud(username: str, capture: Capture) -> None:
    print("\n== petWALK cloud")
    password = getpass.getpass(f"  password for {username} (not stored): ")
    try:
        auth = srp_login(username, password)
    except RuntimeError as e:
        print(f"  login failed: {e}")
        return
    devices = cloud_get("devices", auth)
    capture.save("cloud_devices.json", devices)
    update_info = cloud_get("update_info", auth)
    capture.save("cloud_update_info.json", update_info)
    ids = []
    if isinstance(update_info, dict):
        ids = [s.get("deviceId") for s in update_info.get("update_states") or [] if s.get("deviceId")]
    print(f"  devices: {summarize(devices)}")
    print(f"  device ids from update_info: {ids}")
    for device_id in ids:
        events = cloud_get(f"door_events?deviceID={device_id}&intervalDays=2", auth)
        capture.save(f"cloud_door_events_{device_id}.json", events)
        if isinstance(events, list):
            print(f"  door {device_id}: {len(events)} events in the last 2 days")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--host", help="IP address of the petWALK.control module")
    parser.add_argument("--listen", type=int, default=120, help="seconds to listen for WebSocket pushes (default 120)")
    parser.add_argument("--keepalive", type=int, default=300,
                        help="seconds between read-only DeviceInfo snapshots while listening (0 = off, default 300)")
    parser.add_argument("--cloud-user", help="petWALK app user name / e-mail (password is prompted)")
    parser.add_argument("--out", help="capture directory (default ./petwalk-capture-<timestamp>)")
    args = parser.parse_args()
    if not args.host and not args.cloud_user:
        parser.error("give --host and/or --cloud-user")

    capture = Capture(args.out or f"petwalk-capture-{datetime.now():%Y%m%d-%H%M%S}")
    print(f"Capture directory: {capture.directory}")
    if args.host:
        probe_rest(args.host, capture)
        probe_websocket(args.host, args.listen, args.keepalive, capture)
    if args.cloud_user:
        probe_cloud(args.cloud_user, capture)
    print(f"\nDone. Files in {capture.directory} (contain personal data - review before sharing).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
