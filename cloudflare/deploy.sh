#!/usr/bin/env bash
# 部署 xtby 积分版 Worker 到 Cloudflare。
# 需要预先提供：CLOUDFLARE_API_TOKEN、CLOUDFLARE_ACCOUNT_ID、
# WORKER_NAME、D1_DATABASE_NAME、D1_DATABASE_ID、R2_BUCKET_NAME、POINTS_ADMIN_TOKEN。
set -euo pipefail

: "${CLOUDFLARE_API_TOKEN:?请设置 CLOUDFLARE_API_TOKEN}"
: "${CLOUDFLARE_ACCOUNT_ID:?请设置 CLOUDFLARE_ACCOUNT_ID}"
: "${WORKER_NAME:=xtby-r2-drive}"
: "${D1_DATABASE_NAME:?请设置 D1_DATABASE_NAME}"
: "${D1_DATABASE_ID:?请设置 D1_DATABASE_ID}"
: "${R2_BUCKET_NAME:?请设置 R2_BUCKET_NAME}"
: "${POINTS_ADMIN_TOKEN:?请设置 POINTS_ADMIN_TOKEN（后台管理密钥）}"

WRANGLER="${WRANGLER:-npx --yes wrangler}"

cat > wrangler.toml <<TOML
name = "${WORKER_NAME}"
main = "worker.js"
compatibility_date = "2025-01-01"

[[r2_buckets]]
binding = "R2_BUCKET"
bucket_name = "${R2_BUCKET_NAME}"

[[d1_databases]]
binding = "DB"
database_name = "${D1_DATABASE_NAME}"
database_id = "${D1_DATABASE_ID}"

[vars]
SITE_TITLE = "${SITE_TITLE:-xtby 云盘}"
POINTS_DAILY_REWARD = "${POINTS_DAILY_REWARD:-5}"
POINTS_SIGNUP_BONUS = "${POINTS_SIGNUP_BONUS:-0}"
POINTS_ORDER_TTL_SECONDS = "${POINTS_ORDER_TTL_SECONDS:-86400}"
POINTS_DOWNLOADS_PER_ORDER = "${POINTS_DOWNLOADS_PER_ORDER:-1}"
TOML

echo "→ 部署 Worker ${WORKER_NAME} ..."
$WRANGLER deploy

echo "→ 写入管理员密钥 POINTS_ADMIN_TOKEN ..."
printf '%s' "$POINTS_ADMIN_TOKEN" | $WRANGLER secret put POINTS_ADMIN_TOKEN

echo "完成。请访问："
echo "  用户端 https://<你的域名>/points"
echo "  后台   https://<你的域名>/admin"
