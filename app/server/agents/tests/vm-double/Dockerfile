FROM ubuntu:24.04
ARG http_proxy
RUN apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq systemd systemd-sysv dbus git jq curl \
  bubblewrap openssh-server openssh-client python3-venv python3-pip sudo iproute2 procps ca-certificates xz-utils >/dev/null
CMD ["/sbin/init"]
