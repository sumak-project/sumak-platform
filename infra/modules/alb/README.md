# Application load balancer module

Creates a public, multi-subnet ALB and an HTTP/2 target group for the private
logical gateway. The module reuses an externally managed security group and
does not create DNS, WAF, IAM, VPC, or subnet resources.

`certificate_arn` is optional. When it is empty the module generates a
self-signed certificate (hashicorp/tls) and imports it into ACM (`certificate.tf`;
browsers warn, the key sits in encrypted state); a supplied ARN is used as is and
creates no certificate resources. Output `certificate_source` reports which. The idle timeout, health check, target port,
and connection-draining delay are explicit inputs so runtime values can be
reviewed without changing the module.
