// Exercise the shared cases without modifying Android's test files.
// WebKit refuses even local mock routes under setOffline(true). Handle fixtures
// in page.route and use a context-level deny-all route as the network boundary.
const {mkdtempSync,readFileSync,writeFileSync,unlinkSync,rmdirSync} = require('node:fs');
const {join,resolve} = require('node:path');
const {homedir} = require('node:os');
const {spawnSync} = require('node:child_process');
const base=resolve(__dirname,'../..');
const tmp=mkdtempSync(join(__dirname,'.fixtures-'));
const pw=require.resolve('playwright',{paths:[base,join(homedir(),'.cache/codex-runtimes/codex-primary-runtime/dependencies/node')]});
const files=[];
try {
  for(const name of ['checkin','balance','direct','dashboard']){
    const original=readFileSync(join(base,'tests',name+'.spec.cjs'),'utf8');
    if (!original.includes("page.route('**/*'") || original.includes('route.continue(')) throw Error('Check mock routing');
    const adapted=original
      .replace(/^const \{ chromium \} = require\(require\.resolve\(.*$/m,()=> 'const { webkit: chromium }=require('+JSON.stringify(pw)+');')
      .replace(/chromium\.launch\(\{[^}]*\}\)/g,'chromium.launch({headless:true})')
      .replace('await page.context().setOffline(true);',"await page.context().route('**/*',route=>route.abort());")
      .replaceAll('__dirname, \'../app/src/main/assets',()=>JSON.stringify(join(base,'tests'))+", '../app/src/main/assets")
      // An explicit meta tag keeps the local mock's Chinese labels in UTF-8.
      .replaceAll('<!doctype html><body>', '<!doctype html><meta charset="utf-8"><body>');
    const file=join(tmp,name+'.spec.cjs');
    writeFileSync(file,adapted);
    files.push(file);
  }
  const run=spawnSync(process.execPath,['--test', ...files, join(__dirname,'ios.spec.cjs')],{
    env:{...process.env,SQ_WEBKIT:'1'},stdio:'inherit'
  });
  if(run.error)throw run.error;
  process.exitCode=run.status??1;
} finally {
  for(const file of files)unlinkSync(file);
  rmdirSync(tmp);
}
