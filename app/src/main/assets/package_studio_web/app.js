'use strict';
const $ = id => document.getElementById(id);
const state = {packages:[], filter:'all', detail:null, edits:{}, busy:false, generation:0, preview:null, controls:new Map()};
const descriptions = {
 codePath:'Stored APK directory. The destination must already contain identical base and split APKs.',
 nativeLibraryPath:'Existing native-library directory inside this package’s code directory.',
 version:'Stored version code, decimal. The APK manifest may replace it during scanning.',
 targetSdkVersion:'Stored target SDK. This does not modify the APK manifest or Android runtime.',
 primaryCpuAbi:'Changing the reported ABI does not convert native code.', secondaryCpuAbi:'Optional secondary ABI.',
 ft:'APK file timestamp in hexadecimal milliseconds.',ut:'Last update timestamp in hexadecimal milliseconds.',
 packageSource:'0 unspecified · 1 other · 2 store · 3 local file · 4 downloaded file.',
 appMetadataSource:'Android’s app metadata source enum. This is not the manifest metadata bundle.',
 installer:'Installer package name.',installInitiator:'Package that initiated installation.',
 installOriginator:'Package on whose behalf installation was initiated.',updateOwner:'Package owning future updates.',
 isOrphaned:'Boolean: true or false.',loadingProgress:'Number between 0 and 1.',loadingCompletedTime:'Decimal timestamp.'
};
function notice(text,error=false){for(const id of ['notice','editorNotice','reviewNotice']){const el=$(id);if(el){el.textContent=text;el.classList.toggle('error',error);}}}
function node(tag,text,cls){const e=document.createElement(tag);if(text!==undefined)e.textContent=text;if(cls)e.className=cls;return e;}
function ask(message,accept='Continue'){return new Promise(resolve=>{
 const dialog=$('confirmDialog');$('confirmText').textContent=message;$('confirmYes').textContent=accept;
 dialog.returnValue='cancel';dialog.onclose=()=>resolve(dialog.returnValue==='yes');dialog.showModal();
});}
async function api(action,payload={}){
 if(!window.PackageStudio)throw new Error('Open Package Studio inside IQOOSu.');
 return new Promise((resolve,reject)=>{
  const callback='studio_'+Date.now()+'_'+Math.random().toString(36).slice(2);
  const timer=setTimeout(()=>{delete window[callback];reject(new Error('The command timed out. Refresh to check its outcome before retrying.'));},75000);
  window[callback]=(data,error)=>{clearTimeout(timer);delete window[callback];error?reject(new Error(error)):resolve(data);};
  try{window.PackageStudio.request(action,JSON.stringify(payload),callback);}catch(e){clearTimeout(timer);delete window[callback];reject(e);}
 });
}
async function action(fn){if(state.restart?.active){notice('Android restart is in progress. Follow the status above.');return;}if(state.busy){notice('An operation is still running. Please wait for its result.');return;}state.busy=true;dirty();document.body.setAttribute('aria-busy','true');try{await fn();}catch(e){notice(e.message,true);}finally{state.busy=false;dirty();document.body.removeAttribute('aria-busy');}}
function filtered(){const q=$('search').value.toLowerCase();return state.packages.filter(p=>p.name.toLowerCase().includes(q)&&(state.filter==='all'||(state.filter==='system')===p.system));}
function renderPackages(){const list=filtered();$('count').textContent=list.length;$('packages').replaceChildren();for(const p of list){
 const b=node('button',undefined,'pkg'+(state.detail?.name===p.name?' active':''));b.append(node('span',p.name.split('.').slice(-2).join('.'),'label'),node('span',p.name,'sub'));b.onclick=()=>selectPackage(p.name);$('packages').append(b);
 }if(!list.length)$('packages').append(node('p','No matching packages.','hint'));}
async function selectPackage(name){captureEdits();if(Object.keys(state.edits).length&&!await ask('Discard the unsaved edits for this package?','Discard'))return;await action(async()=>{
 if(!state.detail)state.listScroll=window.scrollY;notice('Reading '+name+'…');state.detail=await api('detail',{package:name});state.edits={};renderDetail();renderPackages();document.body.classList.add('editing');window.scrollTo(0,0);notice('Loaded current package settings. No changes are queued by opening a package.');
 });}
function showTab(tab){for(const el of document.querySelectorAll('.tab'))el.classList.toggle('active',el.dataset.tab===tab);for(const id of ['edit','signing','xml','dump'])$(id+'Panel').hidden=id!==tab;}
function dirty(){for(const id of ['apply','recover','discard','stage'])$(id).disabled=state.busy||!!state.restart?.active;const n=Object.keys(state.edits).length;$('dirty').textContent=n?n+' changed field'+(n===1?'':'s'):'No changes';$('review').disabled=state.busy||!state.detail;$('review').textContent=state.busy?'Working…':'Review changes';}
function captureEdits(){const edits={};for(const [key,read]of state.controls){const value=read();if(value!==undefined)edits[key]=value;}state.edits=edits;dirty();}
function bindControl(f,input,read){state.controls.set(f.key,()=>{const value=read();return value===f.value?undefined:value;});for(const event of ['input','change','blur','compositionend'])input.addEventListener(event,captureEdits);input.addEventListener('paste',()=>setTimeout(captureEdits,0));}
function renderDetail(){const d=state.detail;$('empty').hidden=true;$('selected').hidden=false;$('packageName').textContent=d.name;$('pathSummary').textContent=d.paths;$('xml').textContent=d.xml.replace(/></g,'>\n<');$('dump').textContent='';$('fields').replaceChildren();$('signingFields').replaceChildren();
 state.controls.clear();
 const certificates=d.fields.filter(f=>f.kind==='certificate');$('signingSummary').textContent=certificates.length?'Stored signature scheme: '+(d.signatureScheme||'unspecified')+' · '+certificates.length+' certificate record(s).':'This package has no stored signing certificate entries.';
 for(const f of d.fields){const signing=f.kind==='certificate',row=node('div',undefined,'field'),head=node('div',undefined,'field-head'),label=node('label',f.label||f.key);head.append(label);row.append(head);
  if(f.editable){
   const input=node(signing?'textarea':'input',undefined,'value');input.id='field-'+f.key;label.htmlFor=input.id;input.autocomplete='off';input.spellcheck=false;row.append(input);
   if(signing){
    input.rows=7;input.value='';input.placeholder='Paste replacement DER hex or PEM here. Leave blank to keep the current certificate.';input.setAttribute('aria-label',(f.label||f.key)+' replacement DER hex or PEM');
    bindControl(f,input,()=>input.value.trim()===''?undefined:input.value);
    const reset=node('button','Reset','secondary');reset.type='button';reset.onclick=()=>{input.value='';captureEdits();notice('Replacement cleared. The current certificate is unchanged.');};head.append(reset);
    const stored=node('details'),summary=node('summary','View current DER');stored.append(summary,node('pre',f.value));row.append(stored);
    const c=f.certificate;row.append(node('small','Current SHA-256: '+c.sha256),node('small','Subject: '+c.subject),node('small','Issuer: '+c.issuer),node('small',c.publicKeyAlgorithm+' · '+c.bytes+' bytes · shared index '+f.index+(f.flags?' · lineage flags '+f.flags:'')),node('small','Paste the complete replacement above, then choose Review changes.'));
   }else{
    const mode=node('button',f.present?'Keep':'Not set','secondary field-mode');mode.type='button';mode.value='keep';mode.setAttribute('aria-label','Action for '+f.key);head.append(mode);
    input.value=f.value??'';input.disabled=true;bindControl(f,input,()=>mode.value==='keep'?undefined:mode.value==='remove'?null:input.value);
    mode.onclick=()=>{const dialog=$('modeDialog');$('modeTitle').textContent=f.label||f.key;$('modeOptions').replaceChildren();
     const options=[['keep',f.present?'Keep current':'Not set'],['set','Set value']];if(f.removable&&f.present)options.push(['remove','Remove']);
     for(const [value,text]of options){const b=node('button',text,'secondary');b.onclick=()=>{mode.value=value;mode.textContent=value==='keep'?(f.present?'Keep':'Not set'):text;input.disabled=value!=='set';captureEdits();dialog.close();if(!input.disabled)input.focus();};$('modeOptions').append(b);}dialog.showModal();
    };if(descriptions[f.key])row.append(node('small',descriptions[f.key]));
   }
  }else{head.append(node('span','ANDROID-OWNED','tag'));row.append(node('div',f.value??'Not set','readonly'));}
  $(signing?'signingFields':'fields').append(row);
 }dirty();showTab('edit');}
function renderDiff(){const box=$('diff');box.replaceChildren();for(const [key,value]of Object.entries(state.preview.changes)){const field=state.detail.fields.find(f=>f.key===key),old=state.preview.previous[key];const row=node('div',undefined,'diff-row');row.append(node('strong',field?.label||key),node('pre','Before: '+(old===null?'[not set]':JSON.stringify(old))),node('pre','After:  '+(value===null?'[remove]':JSON.stringify(value))));box.append(row);}}
let restartTimer;
function renderRestart(s){
 state.restart=s;const banner=$('restartStatus');banner.hidden=s.phase==='idle';
 $('restartMessage').textContent=s.message||'';
 const failed=['failed','interrupted','warning'].includes(s.phase);
 banner.classList.toggle('error',failed);banner.classList.toggle('running',!!s.active);
 $('restartTitle').textContent=s.active?'Restart in progress':failed?'Restart needs attention':'Restart finished';
 dirty();clearTimeout(restartTimer);
 if(s.active)restartTimer=setTimeout(pollRestart,1800);
}
async function pollRestart(){
 if(state.busy){restartTimer=setTimeout(pollRestart,1800);return;}
 try{const wasActive=state.restart?.active;renderRestart(await api('restart-status'));if(wasActive&&!state.restart.active)await refresh();}
 catch(e){$('restartMessage').textContent='Waiting for the restart status. Reconnecting to root access...';restartTimer=setTimeout(pollRestart,3000);}
}
async function refreshStatus(){const s=await api('status');state.status=s;$('recovery').hidden=!s.unconfirmed;if(s.unconfirmed)$('recoveryText').textContent=s.unconfirmed.package+' - Unfinished transaction';$('queue').hidden=!s.pending;if(s.pending)$('queueText').textContent=s.pending.package+' · '+Object.keys(s.pending.changes).join(', ');$('history').replaceChildren();
 if(!s.history.length)$('history').append(node('span','No edits have been applied.','muted'));
 for(const tx of s.history){const row=node('div',undefined,'transaction');row.append(node('strong',tx.package),node('div',tx.status+' · '+tx.id,'status'));if(tx.error)row.append(node('p',tx.error,'hint'));
  row.append(node('pre',JSON.stringify(tx.changes,null,2)));
  if(['applied','booted-android-rewrote-values'].includes(tx.status)){const b=node('button','Queue undo','secondary');b.onclick=()=>action(async()=>{if(!await ask('Queue an undo of this transaction? Review it before restarting Android.','Queue undo'))return;await api('revert',{id:tx.id});await refreshStatus();notice('Undo queued. Apply and restart Android when ready.');});row.append(b);}$('history').append(row);
 }return s;}
async function refresh(){if(state.busy)return;try{renderRestart(await api('restart-status'));}catch(e){notice(e.message,true);return;}if(state.restart.active)return;await action(async()=>{notice('Reading package records…');const r=await api('list');state.packages=r.packages;renderPackages();await refreshStatus();notice(r.count+' package records loaded. Select a package to inspect its metadata.');});}
$('refresh').onclick=refresh;$('search').oninput=renderPackages;
for(const b of document.querySelectorAll('.filter'))b.onclick=()=>{state.filter=b.dataset.filter;document.querySelectorAll('.filter').forEach(x=>x.classList.toggle('active',x===b));renderPackages();};
for(const b of document.querySelectorAll('.tab'))b.onclick=()=>showTab(b.dataset.tab);
$('loadDump').onclick=()=>action(async()=>{notice('Loading Android package details…');$('dump').textContent=(await api('dump',{package:state.detail.name})).text;notice('Android details loaded.');});
$('review').onclick=()=>action(async()=>{captureEdits();state.preview=null;if(!Object.keys(state.edits).length){notice('No edits entered. Paste a replacement certificate in Signing, or choose Set value for a metadata field.',true);return;}notice('Validating the change preview…');state.preview=await api('preview',{package:state.detail.name,token:state.detail.token,changes:state.edits});renderDiff();$('reviewPackage').textContent=state.detail.name;$('reviewDialog').showModal();notice('Validated preview. Nothing is queued until you choose Queue edit.');});
$('stage').onclick=()=>action(async()=>{const b=$('stage');b.disabled=true;try{notice('Validating edits and saving the queue…');await api('stage',{package:state.preview.package,token:state.preview.token,changes:state.preview.changes});$('reviewDialog').close();state.edits={};state.preview=null;renderDetail();await refreshStatus();notice('Queued. Choose Apply and restart Android when ready. The live database is unchanged.');}finally{b.disabled=false;}});
$('discard').onclick=()=>action(async()=>{if(!await ask('Discard the queued edit?','Discard'))return;await api('discard');await refreshStatus();notice('Queued edit discarded.');});
$('apply').onclick=()=>action(async()=>{
 const id=state.status?.pending?.id;if(!id){notice('No edit is queued. Refresh to check the current queue.',true);return;}
 if(!await ask('Apply this queued edit and restart Android? Open apps will close and unsaved work may be lost. A private database backup is saved first. Signing mismatches can prevent a package or its updates from loading. Android may restore APK-derived values.','Apply & restart'))return;
 renderRestart(await api('apply',{id}));notice('A soft reboot restarts Android without rebooting the kernel. Reopen Package Studio afterward to see the result.');
});
$('recover').onclick=()=>action(async()=>{
 const id=state.status?.unconfirmed?.id;if(!id)return;
 if(!await ask('Restore the full package database backup and restart Android? Changes to package records since that backup will be replaced. Open apps will close.','Restore & restart'))return;
 renderRestart(await api('recover',{id}));notice('Backup recovery is starting. Reopen Package Studio after Android restarts to see the result.');
});
$('selftest').onclick=()=>action(async()=>{notice('Checking parser, edit validation and signing references?');const r=await api('selftest');notice(r.status==='passed'?'Checks passed. Live package database unchanged.':JSON.stringify(r));});
window.studioBack=()=>{
 const dialog=document.querySelector('dialog[open]');if(dialog){dialog.close();return true;}
 if(state.busy){notice('Wait for the current action to finish.');return true;}
 if(!state.detail)return false;
 captureEdits();(async()=>{if(Object.keys(state.edits).length&&!await ask('Discard unsaved changes and return to packages?','Discard'))return;
 state.detail=null;state.edits={};state.controls.clear();$('selected').hidden=true;$('empty').hidden=false;document.body.classList.remove('editing');renderPackages();window.scrollTo(0,state.listScroll||0);
 })();return true;
};
$('backToList').onclick=window.studioBack;
refresh();
