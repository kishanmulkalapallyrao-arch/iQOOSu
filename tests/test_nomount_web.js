// Exercise the generated production functions with a command bridge stub.
const fs = require('fs'), vm = require('vm'), assert = require('assert');
const source = fs.readFileSync('app/src/main/assets/nomount_web/index.js', 'utf8');
const names = ['checkedExec','readExclusionsJson','writeExclusionsJson','loadModule','unloadModule','addExclusion','removeExclusion'];
let functions = source.slice(0, source.indexOf('let _cbId'));
for (const name of names.filter(n => n !== 'checkedExec')) {
 const re = new RegExp('async function '+name+'\\([^]*?\\n\\}');
 const match = source.match(re);assert(match, name);functions += '\n'+match[0];
}
const commands = [], notices = [];let response;
const context = {console, btoa:s=>Buffer.from(s,'binary').toString('base64'),unescape,encodeURIComponent,
 exec:async cmd=>{commands.push(cmd);return response(cmd);},
 NM_BIN:'/nm',FILES:{exclusions:'/data/exclusions'},NM_DATA:'/data',
 showToast:s=>notices.push(s),translate:s=>s,loadExclusions:async()=>{},
 document:{getElementById:()=>({children:[1]})}};
vm.createContext(context);vm.runInContext(functions, context);
let count=0;
function ok(value){assert(value);count++;}
async function rejects(p){await assert.rejects(p);count++;}
(async()=>{
 for(const uid of ['0','10001','2147483647'])ok(vm.runInContext(`validUid(${JSON.stringify(uid)})`,context));
 for(const uid of ['-1','1;id','1e3','2147483648','',null])ok(!vm.runInContext(`validUid(${JSON.stringify(uid)})`,context));
 for(const id of ['../a','.hidden','x;id','x/y',''])await rejects(context.loadModule(id));
 ok(commands.length===0);
 response=()=>({errno:7,stdout:'kernel refused',stderr:''});await rejects(context.loadModule('good'));
 commands.length=0;await context.addExclusion('10001','name','pkg');ok(commands.length===1); // failed metadata read, no mutation
 for(const data of ['{}','null','[null]','[{"uid":"1;id"}]','[{"uid":2147483648}]','broken']){
  response=()=>({errno:0,stdout:data});await rejects(context.readExclusionsJson());
 }
 response=()=>({errno:0,stdout:'[{"uid":10001,"label":"valid"}]'});ok((await context.readExclusionsJson())[0].uid===10001);
 commands.length=0;response=cmd=>({errno:cmd.includes('uid add')?7:0,stdout:'[]'});
 await context.addExclusion('10001','name','pkg');ok(!commands.some(c=>c.includes('base64')));
 commands.length=0;response=()=>({errno:0,stdout:'[]'});
 await context.addExclusion('10001',"' $(id) <script>",'pkg');ok(commands.some(c=>c.includes('uid add 10001')));
 ok(commands.filter(c=>c.includes('base64')).every(c=>!c.includes('$(id)')));
 response=()=>({errno:3,stdout:'',stderr:'disk full'});await rejects(context.writeExclusionsJson([]));
 ok(vm.runInContext(`escapeHtml('<img onerror="x">&')`,context)==='&lt;img onerror=&quot;x&quot;&gt;&amp;');
 console.log(count+' NoMount WebUI assertions PASS');
})().catch(e=>{console.error(e);process.exitCode=1;});
