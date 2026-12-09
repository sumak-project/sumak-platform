# DEV private administrative access

Two security group rules that let the SSM bastion reach the private EKS API:
bastion egress and cluster ingress on TCP 443. No public endpoint or IAM change.

```bash
terraform init && terraform plan
aws ssm start-session --target <bastion-instance-id> \
  --document-name AWS-StartPortForwardingSessionToRemoteHost \
  --parameters host=<eks-api-host>,portNumber=443,localPortNumber=18443
aws eks update-kubeconfig --name sumak-dev
kubectl config set-cluster <cluster-arn> --server=https://127.0.0.1:18443 \
  --tls-server-name=<eks-api-host>
```
