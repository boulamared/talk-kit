#!/usr/bin/env python3
"""
One-time sign-in that lets the companion write to the event's Sheet and CV folder through Google's Workspace MCP
servers. Run it on your own computer, sign in with the Google account that owns the Sheet, and it writes the five
GOOGLE_* lines to a private file (mode 600). Copy those lines into ~/talk-live/.env on the VPS, then restart.

    python3 scripts/google-mcp-token.py [output file, default ~/aem-google-mcp.env]

It asks for the OAuth client ID and secret (a "Desktop app" client), the Sheet's link and the CV
folder's link. Nothing is printed except where the file went: the refresh token never shows on screen.
"""
import base64, getpass, hashlib, http.server, json, os, re, secrets, sys, threading, urllib.parse, urllib.request, webbrowser

SCOPES = "https://www.googleapis.com/auth/spreadsheets https://www.googleapis.com/auth/drive"


def ask_id(prompt, pattern):
    value = input(prompt).strip()
    found = re.search(pattern, value)
    return found.group(1) if found else value


def main():
    out = os.path.expanduser(sys.argv[1] if len(sys.argv) > 1 else "~/aem-google-mcp.env")
    client_id = input("OAuth client ID: ").strip()
    client_secret = getpass.getpass("OAuth client secret (hidden): ").strip()
    sheet = ask_id("Link to the event's Google Sheet: ", r"/spreadsheets/d/([A-Za-z0-9_-]+)")
    folder = ask_id("Link to the CV folder in Drive: ", r"/folders/([A-Za-z0-9_-]+)")
    if not (client_id and client_secret and sheet and folder):
        sys.exit("All four are needed.")

    verifier = secrets.token_urlsafe(64)
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
    state = secrets.token_urlsafe(16)
    got = {}

    class Back(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            query = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
            if query.get("state", [""])[0] == state:
                got.update({k: v[0] for k, v in query.items()})
            self.send_response(200)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.end_headers()
            self.wfile.write("Done. You can close this tab and go back to the terminal.".encode())

        def log_message(self, *args):
            pass

    server = http.server.HTTPServer(("127.0.0.1", 0), Back)
    redirect = f"http://127.0.0.1:{server.server_port}/"
    url = "https://accounts.google.com/o/oauth2/v2/auth?" + urllib.parse.urlencode({
        "client_id": client_id, "redirect_uri": redirect, "response_type": "code", "scope": SCOPES,
        "access_type": "offline", "prompt": "consent", "state": state,
        "code_challenge": challenge, "code_challenge_method": "S256"})
    print("\nOpening your browser to sign in. If it does not open, paste this link into it:\n" + url + "\n")
    webbrowser.open(url)
    thread = threading.Thread(target=server.handle_request)
    thread.start()
    thread.join(300)
    server.server_close()
    if "code" not in got:
        sys.exit("No sign-in came back: " + got.get("error", "it timed out after 5 minutes."))

    form = urllib.parse.urlencode({"grant_type": "authorization_code", "code": got["code"], "redirect_uri": redirect,
                                   "client_id": client_id, "client_secret": client_secret, "code_verifier": verifier}).encode()
    try:
        with urllib.request.urlopen(urllib.request.Request("https://oauth2.googleapis.com/token", data=form), timeout=20) as r:
            reply = json.load(r)
    except urllib.error.HTTPError as e:
        sys.exit("Google refused the sign-in: " + json.load(e).get("error", str(e.code)))
    refresh = reply.get("refresh_token")
    if not refresh:
        sys.exit("Google gave no refresh token. Remove this app's access in your Google account, then run this again.")
    granted = set(reply.get("scope", "").split())
    missing = set(SCOPES.split()) - granted
    if missing:
        sys.exit("Sign in again and tick every box: Sheets and Drive access are both needed.")

    fd = os.open(out, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(f"GOOGLE_CLIENT_ID={client_id}\nGOOGLE_CLIENT_SECRET={client_secret}\nGOOGLE_REFRESH_TOKEN={refresh}\n"
                f"GOOGLE_SHEET_ID={sheet}\nGOOGLE_CV_FOLDER_ID={folder}\n")
    print(f"Saved to {out} (only you can read it). Add its lines to ~/talk-live/.env on the VPS, restart, then delete it.")


if __name__ == "__main__":
    main()
