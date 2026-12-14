"""DEV client path: ALB + WAF -> api-gateway -> Keycloak token / BFF GraphQL -> gRPC. Read only."""
import json, os, subprocess, ssl, sys, urllib.parse
def pw():
    import base64
    o = subprocess.run(["kubectl","-n","sumak-dev","get","secret","keycloak-secrets","-o","jsonpath={.data.DEMO_USER_PASSWORD}"],check=True,capture_output=True,text=True,env={**os.environ,"AWS_PROFILE":"sumak-dev","AWS_REGION":"us-east-1"}).stdout
    return base64.b64decode(o).decode()
ALB, HOST = "sumak-dev-1117037935.us-east-1.elb.amazonaws.com", "dev.sumak.test"
CA = os.path.expanduser("~/.sumak/tls/dev/selfsigned.crt")
def call(path, method="GET", body=None, headers=None, scheme="https"):
    port = 443 if scheme == "https" else 80
    cmd = ["curl","-s","-m","15","--cacert",CA,"--connect-to",f"{HOST}:{port}:{ALB}:{port}","-X",method,"-w","\n%{http_code}"]
    for k,v in (headers or {}).items(): cmd += ["-H",f"@-"] if False else ["-H",f"{k}: {v}"]
    if body is not None: cmd += ["--data-binary","@-"]
    out = subprocess.run(cmd+[f"{scheme}://{HOST}{path}"],input=body,capture_output=True,text=True).stdout
    text, _, code = out.rpartition("\n"); return int(code or 0), text
fails = 0
def check(name, ok, seen):
    global fails; fails += not ok; print("PASS" if ok else "FAIL", name, seen)
def token(user):
    s, t = call("/realms/sumak-dev/protocol/openid-connect/token","POST",urllib.parse.urlencode(
        {"grant_type":"password","client_id":"sumak-dev-cli","username":user,"password":password}),
        {"Content-Type":"application/x-www-form-urlencoded"})
    check(f"token {user}", s == 200, s); return json.loads(t)["access_token"] if s == 200 else ""
def gql(q, tok):
    h = {"Content-Type":"application/json"}
    if tok: h["Authorization"] = "Bearer " + tok
    s, t = call("/graphql","POST",json.dumps({"query":q}),h)
    try: return s, json.loads(t)
    except ValueError: return s, {}
password = pw()
for p, want in [("/health",200),("/health/ready",200),("/actuator/health",401),("/admin/master/console/",401)]:
    s,_ = call(p); check("GET "+p, s == want, s)
su, wa = token("demo-superadmin"), token("demo-works-admin")
for name, q, field in [("myAdminIdentity","{ myAdminIdentity { accountRef version } }","myAdminIdentity"),
    ("institutionalUsers","{ institutionalUsers(first: 10) { edges { node { accountRef status } } } }","institutionalUsers"),
    ("ageThresholds","{ ageThresholds { registrationAge voteAge incidentAge ruleVersion } }","ageThresholds"),
    ("configuration",'{ configuration(keys: ["AGE_THRESHOLDS"]) { key version state } }',"configuration")]:
    s, r = gql(q, su); check("graphql "+name, s == 200 and not r.get("errors") and bool((r.get("data") or {}).get(field)), s)
s, r = gql("{ institutionalUsers(first: 10) { edges { node { accountRef } } } }", wa)
codes = [str(e.get("extensions",{}).get("code") or e.get("message")) for e in r.get("errors",[])]
check("works admin denied", s == 200 and any("FORBIDDEN" in c for c in codes), (s, codes))
for name, tok in [("no token",None),("bad token","x.y.z"),("altered token",su[:-8]+("AAAAAAAA" if not su.endswith("AAAAAAAA") else "BBBBBBBB"))]:
    s,_ = gql("{ ageThresholds { voteAge } }", tok); check("graphql "+name, s == 401, s)
s,_ = call("/realms/master/protocol/openid-connect/token","POST","grant_type=password",{"Content-Type":"application/x-www-form-urlencoded"}); check("master realm token", s == 401, s)
s,_ = call("/health?q=%3Cscript%3Ealert(1)%3C%2Fscript%3E"); check("WAF script probe", s == 403, s)
s,_ = call("/health", scheme="http"); check("HTTP port 80", s in (0,301), s)
print("failures", fails); sys.exit(bool(fails))
