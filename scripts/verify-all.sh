#!/usr/bin/env bash
# Unified zero-cost shift-left verification gate for ExpressiveLauncher.
# macOS Bash 3.2 and Ubuntu Linux compatible.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd -P)"
REPORT_DIR="${REPO_ROOT}/.reference/reports"
LOG_FILE="${REPORT_DIR}/verify-latest.log"
RUN_GRADLE=0
RUN_ERRORPRONE=0
SCAN_MODE="dir"

usage() {
  cat <<'EOF'
Usage: scripts/verify-all.sh [--gradle] [--errorprone] [--git-history]
  --gradle       Also run Gradle Expressive debug unit tests
  --errorprone   Run opt-in Error Prone + NullAway check on Expressive debug Java sources
  --git-history  Scan full git history with betterleaks instead of working tree
  -h, --help     Show help
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --gradle) RUN_GRADLE=1; shift ;;
    --errorprone) RUN_ERRORPRONE=1; shift ;;
    --git-history) SCAN_MODE="git"; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown option: $1" >&2; usage >&2; exit 2 ;;
  esac
done

export PATH="$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"
mkdir -p "$REPORT_DIR"

{
  echo "ExpressiveLauncher Shift-Left Verification"
  echo "Timestamp (ET): $(TZ=America/New_York date)"
  echo "Repo: ${REPO_ROOT}"

  # Gate 1: Secrets (Betterleaks v2) & Attribution
  if command -v betterleaks >/dev/null 2>&1; then
    echo "=== [GATE] Betterleaks v2 (${SCAN_MODE}) ==="
    if [ "$SCAN_MODE" = "git" ]; then
      perl -e 'alarm 120; exec @ARGV' -- \
        betterleaks git --config "${REPO_ROOT}/.betterleaks.toml" --no-color "$REPO_ROOT"
    else
      perl -e 'alarm 60; exec @ARGV' -- \
        betterleaks fs --config "${REPO_ROOT}/.betterleaks.toml" --no-color "$REPO_ROOT"
    fi
  else
    echo "[warn] betterleaks not installed; install via: brew install betterleaks"
  fi

  if [ -f "${REPO_ROOT}/ci/check_attribution.py" ]; then
    echo "=== [GATE] Attribution guard ==="
    (cd "$REPO_ROOT" && perl -e 'alarm 60; exec @ARGV' -- python3 -B ci/check_attribution.py)
  fi

  if [ -d "${REPO_ROOT}/ci/tests" ]; then
    echo "=== [GATE] Python CI unit tests ==="
    (cd "$REPO_ROOT" && perl -e 'alarm 120; exec @ARGV' -- python3 -B -m unittest discover -s ci/tests -p 'test_*.py')
  fi

  # Gate 2: Opengrep custom security rules + OSV-Scanner
  if command -v opengrep >/dev/null 2>&1 && [ -f "${REPO_ROOT}/.opengrep/expressive-security.yaml" ]; then
    echo "=== [GATE] Opengrep Expressive security rules ==="
    perl -e 'alarm 120; exec @ARGV' -- \
      opengrep scan --config "${REPO_ROOT}/.opengrep/expressive-security.yaml" "${REPO_ROOT}/android"
  fi

  if command -v osv-scanner >/dev/null 2>&1; then
    echo "=== [GATE] OSV-Scanner v2 ==="
    set +e
    perl -e 'alarm 120; exec @ARGV' -- osv-scanner scan source -r "$REPO_ROOT"
    OSV_RC=$?
    set -e
    if [ "$OSV_RC" -ne 0 ] && [ "$OSV_RC" -ne 128 ]; then
      echo "[warn] osv-scanner reported advisories (rc=${OSV_RC}); inspect log above"
    fi
  fi

  # Gate 3 (Optional): Gradle Expressive unit tests & Error Prone/NullAway
  if [ "$RUN_ERRORPRONE" -eq 1 ]; then
    echo "=== [GATE] Opt-in Error Prone + NullAway (Expressive Debug) ==="
    (cd "$REPO_ROOT" && perl -e 'alarm 600; exec @ARGV' -- ./gradlew --no-scan -PenableErrorProne=true compileLawnWithQuickstepExpressiveDebugJavaWithJavac)
  fi

  if [ "$RUN_GRADLE" -eq 1 ]; then
    echo "=== [GATE] Gradle Expressive Debug Unit Tests ==="
    (cd "$REPO_ROOT" && perl -e 'alarm 600; exec @ARGV' -- ./gradlew --no-scan testLawnWithQuickstepExpressiveDebugUnitTest)
  fi

  echo "VERIFY_ALL=OK"
} 2>&1 | tee "$LOG_FILE"
