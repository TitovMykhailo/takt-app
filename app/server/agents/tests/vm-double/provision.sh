#!/bin/bash
# Test double of the VM, inside a container: real systemd, git, ssh and bwrap; GitHub, TAKT and Codex are STUBS.
# It checks the runner's mechanics. It says nothing about the real Codex.
set -e
SRC=/src
mkdir -p /opt/node/bin; printf '#!/bin/sh\necho v22.0.0-STUB\n' > /opt/node/bin/node; chmod 755 /opt/node/bin/node
cat > /usr/local/bin/codex <<'C'
#!/bin/bash
case "$1" in
 --version) echo "codex-cli 0.179.0 (STUB)";;
 login) echo "Logged in using ChatGPT";;
 sandbox) shift; while [ "$1" != -- ]; do [ "$1" = -C ] && W=$2; shift; done; shift
   exec bwrap --ro-bind / / --dev /dev --proc /proc --bind "$W" "$W" --unshare-net --chdir "$W" "$@";;
 exec) [[ "$*" == *TAKT-OK* ]] && { echo '{"type":"item.completed","text":"TAKT-OK"}'; exit 0; }
   while [ $# -gt 0 ]; do [ "$1" = -o ] && O=$2; shift; done; cat >/dev/null
   echo '{"type":"turn.completed","usage":{"input_tokens":1,"cached_input_tokens":0,"output_tokens":1}}'
   if [ "$(cat /etc/codex-stub-mode 2>/dev/null)" = limit ]; then echo '{"type":"turn.failed","error":{"message":"usage limit reached | try again later (someone@example.com)"}}'; exit 1; fi
   [ -n "$O" ] && echo '{"summary":"STUB","findings":[{"severity":"Low","title":"t","file":"f","lines":"1","evidence":"e","conditions":"c","impact":"i","fix":"x","regression_test":"r","confidence":"low"}],"changes":"","tests_run":"","not_verified":""}' > "$O"; exit 0;;
esac
C
chmod 755 /usr/local/bin/codex
cat > /usr/local/bin/takt-stub.py <<'P'
from http.server import *
class H(BaseHTTPRequestHandler):
    def do_GET(s): s.send_response(200); s.end_headers(); s.wfile.write(b'ok')
    def log_message(*a): pass
ThreadingHTTPServer(('127.0.0.1',8080),H).serve_forever()
P
printf '[Service]\nExecStart=/usr/bin/python3 /usr/local/bin/takt-stub.py\n[Install]\nWantedBy=multi-user.target\n' > /etc/systemd/system/takt.service
systemctl daemon-reload; systemctl enable -q --now takt
# users, disk, runner files, keys: the real lines of codex-setup.sh
avail_gb=30; SRC_DIR=$SRC; say() { echo "== $*"; }
sed -n '/^say "Users codex/,/^say "Production data/p' $SRC/codex-setup.sh | sed '$d' > /tmp/a.sh
sed -n '/^say "Runner, limits/,/^say "Codex sign-in/p' $SRC/codex-setup.sh | sed '$d' > /tmp/b.sh
. /tmp/a.sh; . /tmp/b.sh
# fake github: sshd on 127.0.0.1:22, one deploy key per repo, read key is read-only
useradd -m -s /bin/bash git
mkdir -p /home/git/.ssh; git clone -q --bare /takt /home/git/takt.git; 
git --git-dir=/home/git/takt.git fetch -q /takt '+refs/remotes/origin/*:refs/heads/*'
git init -q --bare -b main /home/git/takt-codex.git
cat > /home/git/gate <<'G'
#!/bin/bash
set -- $1 $SSH_ORIGINAL_COMMAND
[ -z "$2" ] && { echo "Hi TitovMykhailo/$1! You've successfully authenticated, but GitHub does not provide shell access." >&2; exit 1; }
p=$(tr -d "'" <<<"$3"); [ "${p,,}" = "titovmykhailo/$1.git" ] || { echo "ERROR: Repository not found." >&2; exit 1; }
case "$2" in git-upload-pack) ;; git-receive-pack) [ "$1" = takt-codex ] || { echo "ERROR: read only key" >&2; exit 1; };; *) exit 1;; esac
exec $2 /home/git/$1.git
G
chmod 755 /home/git/gate
{ echo "command=\"/home/git/gate takt\" $(cat /etc/codex-runner/read_key.pub)"; echo "command=\"/home/git/gate takt-codex\" $(cat /etc/codex-runner/write_key.pub)"; } > /home/git/.ssh/authorized_keys
chown -R git:git /home/git; chmod 700 /home/git/.ssh; chmod 600 /home/git/.ssh/authorized_keys
echo "127.0.0.1 github.com" >> /etc/hosts
printf 'ListenAddress 127.0.0.1\n' >> /etc/ssh/sshd_config; ssh-keygen -A; systemctl disable -q --now ssh.socket || true; systemctl enable -q ssh; systemctl restart ssh; sleep 1
ssh-keyscan -t ed25519 github.com 2>/dev/null > /etc/codex-runner/known_hosts
for k in read write; do ssh -i /etc/codex-runner/${k}_key -o UserKnownHostsFile=/etc/codex-runner/known_hosts -T git@github.com || true; done
runuser -u codex -- sh -c 'umask 077; echo stub > /srv/codex/.codex/auth.json'
