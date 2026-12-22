# IQOOSu TODO

## Deferred: Vector native startup crashes

- [ ] Investigate general Vector/Android 17 compatibility using the captured
  native startup failures. No fix with module injection enabled is verified.
- [ ] Build and test a diagnostic harness using unmodified RootBeer checks
  alongside Android debugging/accessibility status checks. Compare no module,
  the zero-hook diagnostic module, and IQOOSu loaded with hiding disabled.
  RootBeer source was reviewed; this harness has not been built or tested.
- [ ] Fix the separate off-switch behavior: mask 0 currently restores API
  results but does not itself disable Vector module loading. Test disabled-state
  persistence and preservation of user-selected app scope.

Evidence: [Native crash diagnosis](build/BANKING-CRASH-DIAGNOSIS.md).
Both banking apps crashed with a zero-hook module; that isolates module loading
as a sufficient trigger but does not establish the underlying native cause.
Hooks were left disabled, mask 0, with automatic scope setup disabled.
Experimental off-switch/scope edits were reverted and were not installed.

## NoMount and Duck Detector: current remaining work

- [x] Pin NoMount v2.2.0 and implement the IQOOSu lifecycle, rule adapter,
  exclusions and WebUI. Adapter tests use a mock driver.
- [x] Import and verify all 891 HMA scopes; deploy the Settings-query fix.
- [x] Fix scoped SU/root mount exposure across ordinary apps, app zygotes,
  app-zygote children and ordinary isolated services.
- [x] Install IQOOSu 0.8.6, verify restart-readiness failure handling in a
  sandbox, and export the final Duck report.
- [ ] Identify and resolve the actual NoMount module loader EPERM. Root passes
  initial loader admission, but no compatible driver has loaded successfully.
- [ ] Implement and verify a live property mirror before enabling the ADB
  mount overlay. Preserve unrelated property updates and waiting readers.
- [ ] Resolve ADB filesystem/abstract-socket observations while preserving the
  user's requested debugging connection and app networking.
- [ ] Resolve SELinux context/access-query findings without breaking root,
  app zygotes, isolated services, Zygisk or Vector.
- [ ] Resolve native UID visibility. Independent unscoped limited-visibility
  probes reproduce the permission/name mismatch; preserve real permission semantics.
- [ ] Cover concurrent unscoped isolated processes exposing their root mounts
  to scoped app processes; fixture cleanup alone is not a production fix.
- [ ] Explain the remaining anonymous device-minor gap; the detector explicitly
  treats it as a review signal with benign alternative explanations.
- [ ] Test actual NoMount redirection/exclusions on a compatible loaded driver.

The final scan has 1 danger and 5 warnings. The complete 20-section result,
verification scope and limitations are in [DUCK-RETEST.md](DUCK-RETEST.md).
