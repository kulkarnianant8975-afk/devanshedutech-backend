# The image untrusted student programs run in. It holds compilers and nothing else of value:
# no secrets, no source of ours, no network at run time (the runner starts it with --network none).
FROM debian:bookworm-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends python3 gcc g++ libc6-dev default-jdk-headless nodejs coreutils \
 && rm -rf /var/lib/apt/lists/*
# Runs one program under a hard time limit and reports how long it took.
COPY runcase /usr/local/bin/runcase
RUN chmod 0555 /usr/local/bin/runcase
USER 65534:65534
WORKDIR /work
CMD ["sleep", "120"]
