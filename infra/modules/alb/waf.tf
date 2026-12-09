# Regional web ACL of the entry load balancer. Behind Cloudflare the connection
# comes from a Cloudflare address and the client is in CF-Connecting-IP. That
# header is trusted only for Cloudflare sources; any other source is rate limited
# by its connection address, so it cannot be spoofed to evade the limit.
#
# AWSManagedRulesCommonRuleSet keeps SizeRestrictions_BODY active: bodies over
# 8 KB, the part an ALB web ACL can inspect, are blocked.
#
# Sampled requests stay disabled because they would show bearer tokens.
locals {
  managed_rule_groups = {
    AWSManagedRulesCommonRuleSet         = 10
    AWSManagedRulesKnownBadInputsRuleSet = 20
  }
}

resource "aws_wafv2_ip_set" "cloudflare" {
  name               = "${var.name}-cloudflare-ipv4"
  description        = "Published Cloudflare IPv4 ranges."
  scope              = "REGIONAL"
  ip_address_version = "IPV4"
  addresses          = local.cloudflare_ipv4_cidrs

  tags = local.common_tags
}

resource "aws_wafv2_web_acl" "this" {
  name        = "${var.name}-entry"
  description = "Managed rules and per client rate limit for the public entry."
  scope       = "REGIONAL"

  default_action {
    allow {}
  }

  rule {
    name     = "rate-limit-cloudflare-client"
    priority = 1

    action {
      block {}
    }

    statement {
      rate_based_statement {
        limit                 = var.rate_limit
        evaluation_window_sec = 300
        aggregate_key_type    = "FORWARDED_IP"

        forwarded_ip_config {
          header_name       = "CF-Connecting-IP"
          fallback_behavior = "MATCH"
        }

        scope_down_statement {
          ip_set_reference_statement {
            arn = aws_wafv2_ip_set.cloudflare.arn
          }
        }
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${var.name}-rate-cloudflare"
      sampled_requests_enabled   = false
    }
  }

  rule {
    name     = "rate-limit-direct-client"
    priority = 2

    action {
      block {}
    }

    statement {
      rate_based_statement {
        limit                 = var.rate_limit
        evaluation_window_sec = 300
        aggregate_key_type    = "IP"

        scope_down_statement {
          not_statement {
            statement {
              ip_set_reference_statement {
                arn = aws_wafv2_ip_set.cloudflare.arn
              }
            }
          }
        }
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${var.name}-rate-direct"
      sampled_requests_enabled   = false
    }
  }

  dynamic "rule" {
    for_each = local.managed_rule_groups

    content {
      name     = rule.key
      priority = rule.value

      override_action {
        none {}
      }

      statement {
        managed_rule_group_statement {
          vendor_name = "AWS"
          name        = rule.key
        }
      }

      visibility_config {
        cloudwatch_metrics_enabled = true
        metric_name                = "${var.name}-${rule.key}"
        sampled_requests_enabled   = false
      }
    }
  }

  visibility_config {
    cloudwatch_metrics_enabled = true
    metric_name                = "${var.name}-entry"
    sampled_requests_enabled   = false
  }

  tags = local.common_tags
}

resource "aws_wafv2_web_acl_association" "this" {
  resource_arn = aws_lb.this.arn
  web_acl_arn  = aws_wafv2_web_acl.this.arn
}
