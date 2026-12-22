"""Auditable adaptations of NoMount's pinned, readable WebUI source."""
import re

def adapt(js):
    js = js.replace("\r\n", "\n")
    js = '''const escapeHtml = s => String(s ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const validModule = s => /^[A-Za-z0-9_][A-Za-z0-9_.-]*$/.test(s);
const validUid = s => /^\\d+$/.test(String(s)) && Number(s) <= 2147483647;
''' + js
    # Rebuild from the checked adapter rather than shell pipelines which mask errors.
    for action in ('load', 'unload'):
        pattern = r'async function ' + action + r'Module\(modId\) \{.*?\n\}'
        replacement = '''async function %sModule(modId) {
    if (!validModule(modId)) throw new Error('Invalid module ID');
    const result = await exec(`/data/adb/iqoosu/busybox sh /data/adb/modules/nomount/metamount.sh %s ${modId}`);
    if (result.errno) throw new Error(result.stderr || result.stdout || 'NoMount operation failed');
}''' % (action, action)
        js, count = re.subn(pattern, lambda _: replacement, js, flags=re.S)
        assert count == 1, action
    js = js.replace("const [modId, realName, disableStr, skipStr] = line.split('|');", "const [modId, realName, disableStr, skipStr] = line.split('|');\n            if (!validModule(modId)) return '';" )
    js = js.replace('${realName || modId}', '${escapeHtml(realName || modId)}')
    js = js.replace('const modId = card.dataset.moduleId;', "const modId = card.dataset.moduleId; if (!validModule(modId)) return;")
    js = js.replace('blockedUids = parsed.map(String)', 'blockedUids = parsed.map(String).filter(validUid)')
    js = js.replace('${label}', '${escapeHtml(label)}').replace('${pkg}', '${escapeHtml(pkg)}')
    js = js.replace('${app.appLabel}', '${escapeHtml(app.appLabel)}').replace('${app.packageName}', '${escapeHtml(app.packageName)}')
    js = js.replace('if (!uidStr)', 'if (!validUid(uidStr))')
    js = js.replace('async function removeExclusion(uid, name, domItem) {', "async function removeExclusion(uid, name, domItem) {\n    if (!validUid(uid)) return;")
    js = js.replace('uidsBash.push(uid);', "if (!validUid(uid)) throw new Error('Invalid UID'); uidsBash.push(uid);")
    # Corrupt metadata must never be treated as an empty list and overwritten.
    js, count = re.subn(r'async function readExclusionsJson\(\) \{.*?\n\}', lambda _: """async function readExclusionsJson() {
    const result = await checkedExec(`if [ -f ${FILES.exclusions} ]; then cat ${FILES.exclusions}; else echo '[]'; fi`);
    const parsed = JSON.parse(result.stdout.trim());
    if (!Array.isArray(parsed) || parsed.some(a => !a || !validUid(a.uid))) throw new Error('Invalid saved exclusions');
    return parsed;
}""", js, flags=re.S)
    assert count == 1
    js = js.replace("const blockResult = await exec(`${NM_BIN} uid add ${uidStr}`);", "const blockResult = await checkedExec(`${NM_BIN} uid add ${uidStr}`);")
    js = js.replace("const unblockResult = await exec(`${NM_BIN} uid del ${uid}`);", "const currentData = await readExclusionsJson();\n        const unblockResult = await exec(`${NM_BIN} uid del ${uid}`);")
    js = js.replace("const currentData = await readExclusionsJson();\n        const newData", "const newData")
    # Persist a multi-selection only after the kernel accepted it.
    js = js.replace("await writeExclusionsJson(currentData);\n                    await exec(`${NM_BIN} uid add ${uidsBash.join(' ')}`);", "const result = await exec(`${NM_BIN} uid add ${uidsBash.join(' ')}`);\n                    if (result.errno) throw new Error('UID update failed');\n                    await writeExclusionsJson(currentData);")
    js = js.replace('await exec(`${NM_BIN} uid block_isolated ${isChecked ? \'on\' : \'off\'}`);', "const result = await exec(`${NM_BIN} uid block_isolated ${isChecked ? 'on' : 'off'}`);\n            if (result.errno) { e.target.checked = !isChecked; showToast(result.stderr || result.stdout || 'NoMount unavailable'); return; }")
    js = js.replace('allAppsCache = JSON.parse(cachedApps);', 'allAppsCache = JSON.parse(cachedApps).filter(app => app && validUid(app.uid));')
    js = js.replace('expandedCache.map(app => ({', 'expandedCache.filter(app => app && validUid(app.uid)).map(app => ({')
    js = js.replace('${app.uid}', '${escapeHtml(app.uid)}').replace('${app.userId}', '${escapeHtml(app.userId)}')
    js = js.replace('await exec(`rm ${MOD_DIR}/${modId}/disable`); await loadModule(modId);', 'await loadModule(modId); await checkedExec(`rm -f ${MOD_DIR}/${modId}/disable`);')
    js = js.replace('await exec(`touch ${MOD_DIR}/${modId}/disable`)', 'await checkedExec(`touch ${MOD_DIR}/${modId}/disable`)')
    js = js.replace('await exec(wasSkipped ?', 'await checkedExec(wasSkipped ?')
    js = js.replace('await exec(isChecked ? `touch', 'await checkedExec(isChecked ? `touch')
    js = "async function checkedExec(cmd) { const result = await exec(cmd); if (result.errno) throw new Error(result.stderr || result.stdout || 'Operation failed'); return result; }\n" + js
    # Module controls must not overwrite an unrelated module's activation policy.
    # The existing explicit toggles remain user actions; every write is checked.
    js = js.replace('return await exec(cmd);', "const result = await exec(cmd); if (result.errno) throw new Error(result.stderr || result.stdout || 'Save failed'); return result;")
    js = js.replace('active: dVer !== unk,', "active: /^22(?: \\(\\d+\\))?$/.test(dVer),")
    assert '/system/bin/sh /data/adb/iqoosu/compat.sh nomount-' in js
    assert 'try { await exec(script); } catch' not in js
    return js
