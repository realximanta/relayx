"""Query OSV for every resolved Maven runtime coordinate and pinned source revision."""
import json
import pathlib
import sys
import urllib.request

report = pathlib.Path(sys.argv[1])
queries = []
labels = []
for line in report.read_text().splitlines():
    name, version = line.split("\t")
    labels.append(f"{name}:{version}")
    queries.append({"package": {"ecosystem": "Maven", "name": name}, "version": version})
for line in pathlib.Path("scripts/native.lock").read_text().splitlines():
    name, value = line.split("=", 1)
    if name.endswith("_REV"):
        labels.append(f"{name} {value}")
        queries.append({"commit": value})

findings = {}
for start in range(0, len(queries), 100):
    batch = queries[start:start + 100]
    request = urllib.request.Request(
        "https://api.osv.dev/v1/querybatch",
        data=json.dumps({"queries": batch}).encode(),
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(request, timeout=90) as response:
        results = json.load(response)["results"]
    for index, result in enumerate(zip(batch, results, strict=True)):
        vulnerabilities = result[1].get("vulns", [])
        if vulnerabilities:
            findings[labels[start + index]] = [item["id"] for item in vulnerabilities]
report.with_suffix(".json").write_text(json.dumps(findings, indent=2))
print(f"Checked {len(queries)} dependency records. Findings: {findings}")
sys.exit(bool(findings))
