#!/usr/bin/env bash
set -euo pipefail

ip=139.224.119.64
root=/srv/mine-english
acme=/var/lib/mine-english-acme
cert="/etc/letsencrypt/live/$ip"
site=/etc/nginx/sites-available/mine-english
certbot=/opt/mine-english-certbot/bin/certbot
publisher=${SUDO_USER:-admin}

if [[ $(id -u) != 0 ]]; then
    echo 'Run this script with sudo.' >&2
    exit 1
fi

write_config() {
    local file
    file=$(mktemp)
    cat > "$file" <<EOF
server {
    listen 80;
    server_name $ip;
    location ^~ /.well-known/acme-challenge/ {
        root $acme;
        try_files \$uri =404;
    }
    location = /mine-english/health { return 200 "mine-english\n"; }
    location / { return 404; }
}
EOF
    if [[ -s "$cert/fullchain.pem" && -s "$cert/privkey.pem" ]]; then
        cat >> "$file" <<EOF
server {
    listen 443 ssl;
    server_name $ip;
    ssl_certificate $cert/fullchain.pem;
    ssl_certificate_key $cert/privkey.pem;
    ssl_protocols TLSv1.2 TLSv1.3;
    root $root;
    autoindex off;
    location = /mine-english/health { return 200 "mine-english\n"; }
    location = /mine-english/update.json {
        default_type application/json;
        add_header Cache-Control "no-store" always;
        try_files \$uri =404;
    }
    location ~ ^/mine-english/mine-english-[0-9]+\.apk$ {
        default_type application/vnd.android.package-archive;
        add_header Cache-Control "public, max-age=86400";
        add_header Content-Disposition "attachment; filename=mine-english.apk; filename*=UTF-8''%E7%9F%BF%E5%B1%B1%E5%B7%A5%E7%A8%8B%E8%8B%B1%E8%AF%AD.apk";
        try_files \$uri =404;
    }
    location / { return 404; }
}
EOF
    fi
    install -m 0644 "$file" "$site"
    rm -f "$file"
    ln -sfn "$site" /etc/nginx/sites-enabled/mine-english
    if [[ -L /etc/nginx/sites-enabled/default && $(readlink /etc/nginx/sites-enabled/default) == /etc/nginx/sites-available/default ]]; then
        unlink /etc/nginx/sites-enabled/default
    fi
    nginx -t
    systemctl enable --now nginx
    systemctl reload nginx
}

case ${1:-} in
    prepare)
        install -d -m 0755 "$root" "$acme"
        install -d -m 0755 -o "$publisher" -g "$(id -gn "$publisher")" "$root/mine-english"
        write_config
        ;;
    tls)
        if [[ ! -x "$certbot" ]]; then
            python3 -m venv /opt/mine-english-certbot
        fi
        /opt/mine-english-certbot/bin/python -m pip install --quiet 'certbot>=5.4,<6'
        "$certbot" certonly --non-interactive --agree-tos --register-unsafely-without-email --keep-until-expiring \
            --preferred-profile shortlived --webroot --webroot-path "$acme" --ip-address "$ip" \
            --deploy-hook '/usr/bin/systemctl reload nginx'
        write_config
        cat > /etc/systemd/system/mine-english-certbot.service <<EOF
[Unit]
Description=Renew Mine English HTTPS certificate

[Service]
Type=oneshot
ExecStart=$certbot renew --quiet
EOF
        cat > /etc/systemd/system/mine-english-certbot.timer <<'EOF'
[Unit]
Description=Check Mine English certificate renewal twice daily

[Timer]
OnCalendar=*-*-* 00,12:30:00
RandomizedDelaySec=45m
Persistent=true

[Install]
WantedBy=timers.target
EOF
        systemctl daemon-reload
        systemctl enable --now mine-english-certbot.timer
        ;;
    *) echo 'Usage: configure-updates.sh prepare|tls' >&2; exit 2 ;;
esac
