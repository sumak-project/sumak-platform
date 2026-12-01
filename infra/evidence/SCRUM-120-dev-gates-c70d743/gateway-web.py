"""DEV public paths of the api-gateway (admin web): ALB + WAF -> api-gateway. Read only, no credentials."""
import json, os, re, subprocess, sys, datetime as dt
ALB, HOST = "sumak-dev-1117037935.us-east-1.elb.amazonaws.com", "dev.sumak.test"
CA = os.path.expanduser("~/.sumak/tls/dev/selfsigned.crt")
def call(path, method="GET"):
    cmd = ["curl", "-s", "-m", "15", "--path-as-is", "--cacert", CA, "--connect-to", f"{HOST}:443:{ALB}:443", "-D", "-"]
    cmd += ["-I"] if method == "HEAD" else ["-X", method]
    out = subprocess.run(cmd + ["-w", "\n%{http_code}", f"https://{HOST}{path}"], capture_output=True).stdout.decode("utf-8", "replace")
    text, _, code = out.rpartition("\n")
    head, _, body = text.replace("\r\n", "\n").partition("\n\n")
    headers = {k.strip().lower(): v.strip() for k, _, v in (l.partition(":") for l in head.split("\n")[1:])}
    return int(code or 0), headers, body
fails = 0
def check(name, ok, seen):
    global fails; fails += not ok; print("PASS" if ok else "FAIL", name, seen)
print(dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"))
status, headers, page = call("/")
check("GET / 200 html", status == 200 and headers.get("content-type", "").startswith("text/html"), (status, headers.get("content-type")))
for name, want in [("content-security-policy", "default-src 'self'"), ("x-content-type-options", "nosniff")]:
    check("GET / header " + name, want in headers.get(name, ""), headers.get(name))
for name in ["strict-transport-security", "x-frame-options", "referrer-policy", "permissions-policy", "cache-control", "cross-origin-resource-policy"]:
    print("INFO GET / header", name, repr(headers.get(name)))
for path, method in [("/", "HEAD"), ("/index.html", "GET")]:
    s, _, _ = call(path, method); check(f"{method} {path} 200", s == 200, s)
assets = sorted(set(re.findall(r'(?:src|href)="(/assets/[^"]+)"', page)))
check("page references assets", bool(assets), len(assets))
for path in assets:
    s, h, _ = call(path); check("GET " + path, s == 200, (s, h.get("content-type")))
s, h, body = call("/app-config.json")
try: config = json.loads(body)
except ValueError: config = None
check("GET /app-config.json 200 realm only", s == 200 and config == {"realm": "sumak-dev"}, (s, config))
for path in ["/assets", "/assets/", "/assets/missing.js", "/secret.txt", "/index.html/", "/index.html?a=b", "/?a=b", "/login",
             "/app-config.json/", "/app-config.json?a=b", "/favicon.ico", "/robots.txt", "/sitemap.xml", "/graphql",
             "/actuator", "/actuator/health", "/actuator/env", "/admin/", "/admin/master/console/",
             "/realms/sumak-dev/.well-known/openid-configuration", "/realms/sumak-dev/account"]:
    s, _, body = call(path); check("GET " + path + " 401", s == 401 and "<html" not in body, s)
for method in ["POST", "PUT", "PATCH", "DELETE", "OPTIONS"]:
    s, _, _ = call("/", method); check(f"{method} / 401", s == 401, s)
# Encoded and traversal variants: gateway 401, request firewall 400 or WAF 403; never content.
for path in ["//", "/assets/../index.html", "/assets/%2e%2e/index.html", "/assets/..%2f..%2fsecret.txt", "/%2e%2e/%2e%2e/etc/passwd"]:
    s, _, body = call(path); check("GET " + path + " denied", s in (400, 401, 403) and "<html lang" not in body and "root:" not in body, s)
print("failures", fails); sys.exit(bool(fails))
