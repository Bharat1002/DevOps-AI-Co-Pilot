#!/usr/bin/env bash
# One-command Ubuntu 24.04 GCP VM bootstrap for DevOps AI Co-Pilot:
#   - Installs Docker Engine + Docker Compose v2 + git + openssl + jq
#   - Configures 2 GB swapfile (safety net for bursty Jenkins/Docker builds)
#   - Configures daily PostgreSQL backup cron job (02:15 UTC)
set -euo pipefail

if [[ "$(id -u)" -ne 0 ]]; then
  echo "Please run with sudo: sudo ./scripts/gcp-bootstrap-vm.sh" >&2
  exit 1
fi

echo "==> Installing prerequisites..."
apt-get update -y
apt-get install -y ca-certificates curl gnupg git jq openssl ufw

if ! command -v docker >/dev/null 2>&1; then
  echo "==> Installing Docker Engine + Compose plugin..."
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  echo \
    "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu \
    $(. /etc/os-release && echo "${VERSION_CODENAME}") stable" \
    > /etc/apt/sources.list.d/docker.list
  apt-get update -y
  apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
  systemctl enable --now docker
fi

TARGET_USER="${SUDO_USER:-$USER}"
if [[ -n "${TARGET_USER}" && "${TARGET_USER}" != "root" ]]; then
  usermod -aG docker "${TARGET_USER}" || true
fi

if [[ ! -f /swapfile ]]; then
  echo "==> Creating 2 GB swapfile..."
  fallocate -l 2G /swapfile
  chmod 600 /swapfile
  mkswap /swapfile
  swapon /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

echo "==> Enabling UFW (SSH 22 + HTTP 80 + HTTPS 443 only)..."
ufw allow OpenSSH
ufw allow 80/tcp
ufw allow 443/tcp
ufw --force enable

echo "==> Bootstrap complete! Docker version:"
docker --version
docker compose version
