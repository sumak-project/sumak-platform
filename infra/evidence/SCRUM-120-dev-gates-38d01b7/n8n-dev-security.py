import sys, json, uuid, subprocess, urllib.request, urllib.error, datetime as dt
sys.dont_write_bytecode = True
sys.path.insert(0, sys.argv[1]); import send_test as t
def p(name):
    return subprocess.run(["aws","ssm","get-parameter","--profile","sumak-dev-integration","--region","us-east-1","--name",f"/sumak/dev/n8n/{name}","--with-decryption","--query","Parameter.Value","--output","text"],check=True,capture_output=True,text=True).stdout.rstrip("\n")
cred, key = p("webhook-credential"), p("webhook-hmac-key")
url = sys.argv[2]; base = url.split("/hooks/")[0]
fails = 0
def check(name, ok, seen):
    global fails; fails += not ok; print("PASS" if ok else "FAIL", name, seen)
def send(b, c=cred, k=key):
    s, r = t.post(url, json.dumps(b).encode() if isinstance(b, dict) else b, c, k)
    try: j = json.loads(r)
    except ValueError: j = {}
    return s, j
def new(i=None): return t.notification(i or str(uuid.uuid4()), 1)
s,_ = send(new(), c="x"*43); check("wrong credential", s==401, s)
s,_ = send(new(), k="x"*43); check("wrong signing key", s==401, s)
b=new(); b["sentAt"]="2026-01-01T00:00:00Z"; s,_=send(b); check("stale sentAt", s==401, s)
b=new(); b["extra"]=1; s,_=send(b); check("extra field", s==400, s)
b=new(); b["destinationRef"]="UNKNOWN_CHAT"; s,_=send(b); check("unknown destination", s==422, s)
class NR(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*a): return None
def raw(u, method="GET", data=None):
    q=urllib.request.Request(u, data=data, method=method, headers={"Content-Type":"application/json"} if data else {})
    try:
        with urllib.request.build_opener(NR).open(q, timeout=10) as r: return r.status, r.headers
    except urllib.error.HTTPError as e: return e.code, e.headers
def hsts(h): return bool(h.get("Strict-Transport-Security"))
s,h=raw(url,"POST",json.dumps(new()).encode()); check("unsigned request", s==401 and hsts(h), (s,"hsts" if hsts(h) else "no-hsts"))
for path in ["/","/signin","/rest/settings","/api/v1/workflows","/hooks/v1/prod/notify-telegram"]:
    s,h=raw(base+path); check("not public "+path, s==404 and hsts(h), (s,"hsts" if hsts(h) else "no-hsts"))
s,_=raw(url.replace("https://","http://"),"POST",b"{}"); check("HTTP POST redirects to HTTPS", s==301, s)
i=str(uuid.uuid4()); first=json.dumps(new(i)).encode()
s,j=send(first); check("signed delivery", s==200 and j.get("outcome")=="SENT", (s,j.get("outcome")))
s,_=send(first); check("replayed body rejected", s==401, s)
s,j=send(new(i)); check("same deliveryId duplicate", s==200 and j.get("duplicate") is True, (s,j.get("outcome")))
b=new(i); b["variables"]["ruleVersion"]=2; s,_=send(b); check("same id other content conflict", s==409, s)
print("failures", fails); sys.exit(bool(fails))
