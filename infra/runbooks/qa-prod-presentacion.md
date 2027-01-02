# Levantar QA en una cuenta nueva con dominio propio (y dejar prod listo)

Objetivo: QA funcionando por HTTPS con el dominio asignado (p. ej. `alomotolenninqa1.distribuidauce.org`)
sin arreglos manuales. Todo sale de `./sumak up`; el dominio se fija ANTES de crear nada.

## Idea clave
El dominio no depende del ALB: `SUMAK_QA_WEB_ORIGIN` se declara de antemano y el deploy lo usa para
(a) issuer OIDC de api-gateway / bff-admin / identity-svc, (b) `frontendUrl` y redirects del realm de Keycloak
(`infra/k8s/qa/sumak-qa-realm.json`), (c) SAN del certificado del ALB (`additional_dns_names`).
El CNAME se crea DESPUÉS, cuando `up` imprime el DNS del ALB, y no cambia nada más.

## Formato del dominio
El validador (`access.valid_web_origin`) acepta `https://<label>.<base>` cuyo primer label sea `qa` o termine en `qa` + dígitos
(`alomotolenninqa1.distribuidauce.org`, `qa.ejemplo.org`); rechaza dominios pelados, puertos, rutas y mayúsculas.
Para prod aplica la misma regla con `prod` (`alomotolenninprod1...`).

## Pasos
1. Lab encendido (Start Lab, nunca Reset) y credenciales en el perfil `sumak-qa`.
2. `export SUMAK_QA_WEB_ORIGIN=https://<dominio>` y `./sumak up qa` (fases check..notify).
   - El deploy crea solo el bucket de media (`sumak-qa-media-<cuenta>-<region>`, privado, AES256, política para el
     rol de nodos) y fija `MEDIA_S3_BUCKETS`.
   - La fase `admin` crea `sumak-admin`; su clave corta inicial está en Secrets Manager
     `sumak/qa/admin-bootstrap` y se cambia en el primer login.
3. Pedir al administrador del DNS un CNAME `<dominio>` -> DNS del ALB (`sumak-qa-...elb.amazonaws.com`).
4. Con el CNAME activo, certificado de confianza: `scripts/security/entry_certificate_acme.sh qa <dominio>`.
   Sin él el ALB sirve un certificado autofirmado con el SAN correcto (el navegador avisa).
5. Reconstruir el APK con el dominio: `gh workflow run qa-apk.yml --ref dev -f web_origin=https://<dominio> -f preview=false`.
6. Métricas: `scripts/qa/observability.sh` (con `KUBECTL="kubectl --server=..."` si va por el túnel) aplica
   `infra/k8s/qa/observability.yaml` (collector + Prometheus + Grafana) y apunta los servicios al collector.
   Repetirlo tras cada redeploy de servicios (el deploy regenera los ConfigMaps). Abrir Grafana:
   `kubectl -n sumak-qa port-forward svc/grafana 3000:3000` -> http://127.0.0.1:3000 (admin / admin),
   dashboard "SUMAK QA - Servicios". Solo métricas; trazas y logs (Tempo/Loki) no se despliegan.
7. Probar: login en `https://<dominio>`, noticias, subida de foto y reporte desde la mobile.

## Si el dominio cambia con QA ya desplegado
`scripts/qa/switch_host.sh <dominio-nuevo> [host-viejo]` repunta issuer, Keycloak, `identity_account.issuer`
y certificado sin redesplegar (necesita túnel al clúster y a la BD).

## Prod
`./sumak up prod` sigue el mismo flujo en la cuenta de prod. Antes de la demo: PRs aprobados por el ingeniero y
mergeados, imágenes publicadas, y repetir los pasos 3-6 con el dominio de prod.
