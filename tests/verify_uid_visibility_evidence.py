"""Audit captured independent Android UID probes; does not modify the phone.

These expectations describe this pinned device, not a universal Android API
contract. Hidden package names with granted UID permissions are reproducible
outside HMA scope and do not by themselves identify a hiding module.
"""
import json
from pathlib import Path

OUT = Path(__file__).resolve().parents[1] / 'build/evidence/duck'
TARGETS = {
    10044: 'dev.iqoosu.manager',
    10336: 'org.telegram.messenger.web',
    10345: 'app.morphe.manager',
    10347: 'app.revanced.android.gms',
    10352: 'com.microsoft.rdc.androidx',
    10355: 'com.amarnath.tempshell',
}


def main():
    checks = []

    def check(name, condition):
        checks.append({'name': name, 'passed': bool(condition)})

    full, limited = [json.loads((OUT / ('uid-visibility-unscoped-' + name + '.json')).read_text(encoding='utf-8'))
                     for name in ('all', 'limited')]
    check('full visibility permission granted', full['queryAll'] == 0)
    check('limited visibility permission denied', limited['queryAll'] == -1)
    check('limited app sees fewer packages', limited['visibleCount'] < full['visibleCount'])
    for report in (full, limited):
        label = report['package']
        check(label + ': no probe error', 'error' not in report)
        check(label + ': three rounds', len(report['rounds']) == 3)
        check(label + ': repeated results stable', all(r == report['rounds'][0] for r in report['rounds']))
        rows = {r['uid']: r for r in report['rounds'][0]}
        check(label + ': self package visible', label in (rows[report['uid']].get('packages') or []))
        for uid in (-1, 19999, 199999):
            check(label + ': invalid/absent/cross-user UID denied ' + str(uid),
                  all(v == -1 for v in rows[uid]['permissions'].values()))
        check(label + ': cross-user package boundary', rows[199999].get('packagesError') == 'java.lang.SecurityException')
        for uid in (0, 1000):
            check(label + ': privileged permission shortcut ' + str(uid),
                  all(v == 0 for v in rows[uid]['permissions'].values()))
        for uid in TARGETS:
            check(label + ': nonexistent permission denied ' + str(uid),
                  rows[uid]['permissions']['dev.iqoosu.permission.DOES_NOT_EXIST'] == -1)
    f = {r['uid']: r for r in full['rounds'][0]}
    l = {r['uid']: r for r in limited['rounds'][0]}
    for uid, package in TARGETS.items():
        check(package + ': visible with full access', package in (f[uid].get('packages') or []))
        check(package + ': name hidden with limited access', l[uid].get('packages') is None and l[uid].get('name') is None)
        check(package + ': permission grants unchanged', f[uid]['permissions'] == l[uid]['permissions'])
        check(package + ': boot permission granted', l[uid]['permissions']['android.permission.RECEIVE_BOOT_COMPLETED'] == 0)
    result = {'scope': 'saved independent real-device evidence', 'assertions': len(checks),
              'passed': sum(c['passed'] for c in checks), 'checks': checks}
    (OUT / 'uid-visibility-results.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
    failed = [c['name'] for c in checks if not c['passed']]
    assert not failed, failed
    print(f"UID visibility evidence: {len(checks)}/{len(checks)} passed")


if __name__ == '__main__':
    main()
