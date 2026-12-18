"""Require successful push CI and owner-dispatched instrumentation for the release SHA."""
import argparse
import json
import re
import subprocess
import sys


WORKFLOWS = [('fast-ci.yml', 'push'), ('instrumentation.yml', 'workflow_dispatch')]


def passing_run(runs, repo, sha, event):
    # Do not accept an older success if the latest eligible run was cancelled,
    # failed, or is still in progress. Workflow ID is restricted by the endpoint.
    matches = [r for r in runs if r.get('head_sha') == sha and r.get('event') == event
               and r.get('head_branch') == 'main'
               and (r.get('head_repository') or {}).get('full_name') == repo]
    if not matches:
        raise ValueError('no matching run on main at this exact commit')
    latest = max(matches, key=lambda r: (int(r['id']), int(r.get('run_attempt', 1))))
    if latest.get('status') != 'completed' or latest.get('conclusion') != 'success':
        raise ValueError('latest matching run is not completed successfully')
    return int(latest['id'])


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('sha')
    args = p.parse_args()
    if not re.fullmatch(r'[0-9a-f]{40}', args.sha):
        p.error('expected a full commit SHA')
    repo = 'realximanta/relayx'
    for workflow, event in WORKFLOWS:
        endpoint = f'repos/{repo}/actions/workflows/{workflow}/runs?head_sha={args.sha}&branch=main&event={event}&per_page=100'
        data = json.loads(subprocess.check_output(['gh', 'api', endpoint]))
        try:
            runid = passing_run(data['workflow_runs'], repo, args.sha, event)
        except (ValueError, KeyError) as exc:
            sys.exit(f'{workflow}: {exc}; no signing or publication')
        print(f'Verified {workflow}: https://github.com/{repo}/actions/runs/{runid}')


if __name__ == '__main__':
    main()
