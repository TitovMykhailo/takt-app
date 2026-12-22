#!/bin/bash
# What an administrator looks at first. Prints no personal data.
echo "== services"; systemctl is-active takt caddy fail2ban ufw 2>/dev/null | paste -sd' '
echo "== timers"; systemctl list-timers 'takt-*' --no-pager | head -5
echo "== api"; curl -fsS -m 5 http://127.0.0.1:8080/ready; echo
echo "== release"; cat /var/lib/takt/deploy.json 2>/dev/null
echo "== backup"; cat /var/backups/takt/last-backup.json 2>/dev/null; echo
echo "== resources"; uptime; free -m | head -2; df -h / | tail -1
echo "== ports"; ss -tlnp | awk 'NR>1{print $4}' | sort -u | paste -sd' '
