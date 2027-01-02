#!/usr/bin/env bash
# Deploy the product page to leitstand.celox.io (generated from templates/apps/product-page).
#   ./website/deploy.sh          static files only
#   ./website/deploy.sh server   also the release timer, the price service + nginx vhost
#   ./website/deploy.sh prices   only the price service and its seed (app/src/main/resources/prices.json)
set -euo pipefail
cd "$(dirname "$0")"
HOST=root@69.62.121.168
ROOT=/var/www/leitstand.celox.io
SLUG=leitstand

# The price book for the app and the token tracker: see server/leitstand-prices.py.
prices() {
  scp server/leitstand-prices.py "$HOST:/usr/local/sbin/leitstand-prices.py"
  scp server/leitstand-prices.service server/leitstand-prices.timer "$HOST:/etc/systemd/system/"
  ssh "$HOST" "mkdir -p /usr/local/share/leitstand"
  scp ../app/src/main/resources/prices.json "$HOST:/usr/local/share/leitstand/prices-seed.json"
  ssh "$HOST" "chmod 755 /usr/local/sbin/leitstand-prices.py && chmod 644 /usr/local/share/leitstand/prices-seed.json &&
    systemctl daemon-reload && systemctl enable --now leitstand-prices.timer && systemctl start leitstand-prices.service;
    journalctl -u leitstand-prices -n 6 --no-pager -o cat"
}
if [[ "${1:-}" == prices ]]; then prices; exit; fi

# latest.json, prices.json, changelog.md and ssi/ are written on the server by the timer — never delete them from here.
rsync -avz --delete --exclude latest.json --exclude prices.json --exclude changelog.md --exclude ssi/ --exclude files/ --exclude server/ \
  --exclude deploy.sh --exclude README.md --exclude site.json --exclude .gitignore --exclude download.conf --exclude .DS_Store ./ "$HOST:$ROOT/"
ssh "$HOST" "chown -R root:root $ROOT && chmod -R u=rwX,go=rX $ROOT"

if [[ "${1:-}" == server ]]; then
  if ssh "$HOST" 'pgrep -x certbot >/dev/null'; then echo "certbot is running — try again later" >&2; exit 1; fi
  scp server/$SLUG-latest.py "$HOST:/usr/local/sbin/$SLUG-latest.py"
  scp server/$SLUG-latest.service server/$SLUG-latest.timer "$HOST:/etc/systemd/system/"
  scp server/nginx/leitstand.celox.io "$HOST:/etc/nginx/sites-available/leitstand.celox.io"
  ssh "$HOST" "chmod 755 /usr/local/sbin/$SLUG-latest.py &&
    ln -sf /etc/nginx/sites-available/leitstand.celox.io /etc/nginx/sites-enabled/ &&
    nginx -t && systemctl reload nginx &&
    systemctl daemon-reload && systemctl enable --now $SLUG-latest.timer"
  prices
fi

ssh "$HOST" "systemctl start $SLUG-latest.service; journalctl -u $SLUG-latest -n 1 --no-pager -o cat"
