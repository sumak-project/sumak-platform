# QA vs PROD: qué difiere y por qué

Regla (ADR-0012/0013): QA reproduce la arquitectura y el proceso de PROD; solo difieren **escala y parámetros**, y cada
diferencia se justifica. Las diferencias de la columna PROD están **en el código** (Terraform y values de Helm) pero no aplicadas en AWS hasta que el ingeniero promueva y despliegue.

| Recurso | QA (hoy, verificado) | PROD hoy en código | PROD (en código) | Justificación |
|---|---|---|---|---|
| Nodos EKS | 3 x t3.large fijos (`eks-managed-node-group`: min=desired=max=3) | igual (mismo módulo) | 3 x t3.large, sin bajar nunca de 3 (uno por AZ) | El tamaño lo limita Learner Lab (t3 hasta large, 9 EC2 por cuenta). QA corre los 14 servicios con 1 réplica; PROD necesita el tercer nodo para tolerar la caída de una AZ. |
| Réplicas por servicio | 1 (`config/qa/*-values.yaml`) | 2 en api-gateway, bff-admin e identity-svc (`config/prod/*-values.yaml`) | 2 en esos tres (los demás servicios aún no tienen values de PROD) | QA prueba funcionalidad, no disponibilidad; cada réplica extra consume créditos. En PROD la caída de un pod no debe cortar login ni votación. |
| PostgreSQL | RDS `db.t3.medium`, 20 GiB, `multi_az=false` | `multi_az=true`, misma clase `db.t3.medium` | `multi_az=true` | QA tolera una caída de horas y se recrea con `sumak up`; PROD guarda datos reales y de votación: failover automático. La clase no sube porque el módulo limita a `db.t3.medium` (Learner Lab). |
| Backups RDS | retención 1 día, `skip_final_snapshot=false`, `deletion_protection=true` | retención 7 días (`backup_retention_period`) | 7 días (no verificado contra el límite de Learner Lab hasta el apply) | QA es reconstruible; PROD requiere recuperación a un punto en el tiempo. |
| Ciclo de vida | se destruye y recrea para ahorrar créditos | no se destruye | — | Créditos limitados del lab: QA existe mientras se prueba. |
| Certificado y dominio | autofirmado con SAN del dominio hasta que el CNAME exista, luego ACME | igual | ACME (confianza pública) desde el primer día | PROD lo usan ciudadanos reales; el aviso del navegador no es aceptable. |
| Dominio | `alomotolenninqa1.<base>` | — | mismo nombre con `prod` en lugar de `qa` | Convención acordada; `SUMAK_QA_WEB_ORIGIN` se fija antes del `up`. |
| Observabilidad | collector + Prometheus + Grafana, solo métricas, credenciales demo (`admin/admin`), retención 2 días, sin persistencia | no desplegada | mismo stack con volumen persistente, clave real y alertas | En QA basta ver el comportamiento durante la demo; en PROD se necesita historia y alertas (ADR-0008). Trazas y logs (Tempo/Loki) pendientes en ambos. |
| Datos | semillas sintéticas habilitadas | sin semillas | sin semillas | QA necesita datos para probar; PROD nunca mezcla datos sintéticos. |
| Administrador inicial | `sumak-admin`, clave corta inicial, cambio forzado | igual | igual, clave inicial larga generada | En QA la clave corta facilita la demo; en PROD el cambio forzado en el primer acceso la reemplaza y la inicial no se comparte. |
| n8n / Telegram | instancia y bot propios de QA | — | instancia y bot propios de PROD | ADR-0013: nada se comparte entre ambientes. |

## Qué queda pendiente
- Aplicar en AWS (Terraform apply de prod) y validar los límites de Learner Lab para `multi_az` y retención de 7 días.
- Values de PROD para el resto de servicios (hoy solo hay cinco) con 2 réplicas en los críticos (vote-*, keycloak).
- Observabilidad persistente y alertas en PROD.
Todo pasa por dev -> qa -> prod con los gates de ADR-0023.
