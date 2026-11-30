output "load_balancer_dns_name" {
  description = "DNS name of the ingress NLB."
  value       = aws_lb.this.dns_name
}

output "nat_public_ip" {
  description = "Egress address of the application subnet."
  value       = aws_eip.nat.public_ip
}

output "target_group_arn" {
  description = "Target group of the proxy NodePort."
  value       = aws_lb_target_group.https.arn
}
