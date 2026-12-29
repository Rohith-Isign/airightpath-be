FROM eclipse-temurin:21-jdk-jammy

# Language toolchains for the coding-assessment engine. CodeExecutionEngine
# spawns these as real processes on this machine, so a binary that is missing
# here answers 503 COMPILER_UNAVAILABLE to the candidate rather than a compile
# error - the submission is fine, the server is not.
#
# build-essential is what makes C/C++ work: gcc and g++ alone cannot link
# without the libc headers and crt objects it brings.
#
# pipefail: without it a failed curl in "curl | bash" is hidden and the build
# carries on with a half-installed Node.
SHELL ["/bin/bash", "-o", "pipefail", "-c"]
# Versions are not pinned (DL3008): jammy drops superseded package versions, so
# pins break the build. The base image tag and a rebuild are the update path.
# hadolint ignore=DL3008
RUN apt-get update && apt-get install -y --no-install-recommends \
      ca-certificates curl gnupg \
      python3 \
      build-essential \
 && curl -fsSL https://deb.nodesource.com/setup_22.x | bash - \
 && apt-get install -y --no-install-recommends nodejs \
 && rm -rf /var/lib/apt/lists/*

# Prove every toolchain resolves at build time. A broken image should fail here,
# in CI, rather than mid-exam on a candidate's submission.
RUN java -version && javac -version \
 && python3 --version && node --version \
 && gcc --version && g++ --version

# Run as an unprivileged user. Candidate code is compiled and executed by this
# process, so it must not be root. Execution scratch space is java.io.tmpdir
# (/tmp), which any user can write.
RUN groupadd -r -g 1001 appuser  && useradd -r -u 1001 -g 1001 -d /app -s /usr/sbin/nologin appuser

WORKDIR /app
# Rolling application logs (see logging.file in the profile ymls). Mount a volume here to keep them.
RUN mkdir -p /app/logs && chown appuser:appuser /app/logs
COPY --chown=appuser:appuser target/rightpath.jar rightpath.jar
# Numeric (= appuser), so Kubernetes runAsNonRoot can verify it is not root (DL3066).
USER 1001:1001

# One image serves every environment; the port comes from the active profile
# (dev/prod 8081, stage 8082, uat 8083) and the -p mapping at run time. EXPOSE
# is documentation only, so all three are listed rather than one per build.
EXPOSE 8081 8082 8083

ENTRYPOINT ["java","-jar","/app/rightpath.jar"]
