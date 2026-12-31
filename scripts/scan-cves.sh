#!/usr/bin/env bash
# Scan resolved Maven dependencies with OSV-Scanner v2. Findings are advisory.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

scanner=osv-scanner
if ! "$scanner" --version >/dev/null 2>&1; then
    # A mise shim may exist without an active version.
    if installed=$(mise where osv-scanner@2 2>/dev/null); then
        scanner="$installed/osv-scanner"
    else
        echo "Install OSV-Scanner v2 (e.g. mise install osv-scanner@2)." >&2
        exit 2
    fi
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# Export the selected versions without enabling dependency locking in the project.
cat > "$work/scan.gradle" <<'GRADLE'
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.UnresolvedDependencyResult

def release = [] as Set
def other = [] as Set
def tools = ["org.gradle:gradle-core:" + gradle.gradleVersion] as Set

def collectModules = { config, modules ->
    def graph = config.incoming.resolutionResult
    graph.allDependencies.each { dep ->
        if (dep instanceof UnresolvedDependencyResult) throw dep.failure
    }
    graph.allComponents.each { component ->
        if (component.id instanceof ModuleComponentIdentifier) modules.add(component.id.displayName)
    }
}

gradle.settingsEvaluated { settings ->
    collectModules(settings.buildscript.configurations.classpath, tools)
}
gradle.projectsEvaluated {
    gradle.rootProject.allprojects { project ->
        collectModules(project.buildscript.configurations.classpath, tools)
        project.configurations.findAll { it.canBeResolved }.each { config ->
            if (config.name == 'releaseRuntimeClasspath') {
                collectModules(config, release)
            } else if (config.name.endsWith('RuntimeClasspath') || config.name.endsWith('CompileClasspath')) {
                collectModules(config, other)
            } else if (config.name in ['ktfmtCli', 'coreLibraryDesugaring', 'lintClassPath', 'jacocoAgent', 'jacocoAnt']) {
                collectModules(config, tools)
            }
        }
    }
    if (!release || tools.size() == 1) throw new GradleException('Missing release or build dependencies')
    [release: release, other: other - release, build: tools].each { scope, modules ->
        def dir = new File(System.getenv('OSV_WORK'), scope)
        dir.mkdirs()
        new File(dir, 'gradle.lockfile').text = modules.sort().collect { it + '=default\n' }.join()
    }
}
GRADLE
OSV_WORK="$work" ./gradlew --no-configuration-cache -q -I "$work/scan.gradle" help >/dev/null

args=()
for lock in "$work"/*/gradle.lockfile; do
    if [[ -s "$lock" ]]; then args+=(--lockfile "$lock"); fi
done
# OSV exits 1 for findings. Fail on scanner errors or incomplete reports.
status=0
"$scanner" scan source "${args[@]}" --all-packages --all-vulns --format json \
    --output-file "$work/report.json" || status=$?
if (( status > 1 )); then exit "$status"; fi

python3 - "$work" "$status" <<'PY'
import json
import sys
from pathlib import Path

# Baseline from 2026-12-31. Keep exact versions and scopes so changes stand out.
baseline = {
    ("release", "com.google.guava:guava:33.3.1-android"): {"GHSA-xxph-c9ww-hj94"},
    ("other", "com.google.guava:guava:32.0.1-android"): {"GHSA-xxph-c9ww-hj94"},
    ("build", "com.google.guava:guava:33.4.0-jre"): {"GHSA-xxph-c9ww-hj94"},
    ("build", "org.apache.commons:commons-lang3:3.16.0"): {"GHSA-j288-q9x7-2f5v"},
    ("build", "org.bitbucket.b_c:jose4j:0.9.5"): {"GHSA-3677-xxcr-wjqv"},
    ("build", "org.bouncycastle:bcpkix-jdk18on:1.80.2"): {"GHSA-wg6q-6289-32hp"},
    ("build", "org.bouncycastle:bcprov-jdk18on:1.80.2"): {
        "GHSA-9pwp-9qqc-pr26", "GHSA-cggx-vw4r-j93f", "GHSA-qp49-qgx5-5m26",
    },
    ("build", "org.jdom:jdom2:2.0.6"): {"GHSA-2363-cqg2-863c"},
    ("build", "org.jetbrains.kotlin:kotlin-gradle-plugin:2.2.10"): {"GHSA-r937-wjx7-w2jp"},
    ("build", "org.gradle:gradle-core:9.6.0"): {
        f"GRADLE-2026-{n:04d}" for n in (3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 15)
    },
}

work = Path(sys.argv[1])
expected = {
    (lock.parent.name, line.split("=")[0])
    for lock in work.glob("*/gradle.lockfile")
    for line in lock.read_text().splitlines()
}
scanned = set()
advisories = set()
new = 0
for result in json.loads((work / "report.json").read_text())["results"]:
    scope = Path(result["source"]["path"]).parent.name
    for entry in result["packages"]:
        package = entry["package"]
        module = f"{package['name']}:{package['version']}"
        scanned.add((scope, module))
        for vuln in entry.get("vulnerabilities", []):
            key = vuln["id"]
            advisories.add(key)
            known = key in baseline.get((scope, module), set())
            if not known:
                new += 1
            severity = vuln.get("database_specific", {}).get("severity", "UNKNOWN")
            cve = next((a for a in vuln.get("aliases", []) if a.startswith("CVE-")), key)
            print("known" if known else "NEW", scope, module, severity, cve, f"https://osv.dev/vulnerability/{key}")

if not expected or expected != scanned or (sys.argv[2] == "1" and not advisories):
    sys.exit("Incomplete OSV scan. Check scanner output and dependency resolution.")
print(f"{len(advisories)} distinct advisories, {new} new matches.")
PY
