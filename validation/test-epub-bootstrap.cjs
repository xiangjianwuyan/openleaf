'use strict';
// Run from any directory: node validation/test-epub-bootstrap.cjs [--before path/to/backup.zip]
// Compiles only an isolated EpubPageLayout copy and a stdout probe, never the Android app.
const fs = require('node:fs');
const path = require('node:path');
const cp = require('node:child_process');
const vm = require('node:vm');
const zlib = require('node:zlib');
const assert = require('node:assert/strict');
const root = path.resolve(__dirname, '..');
const sourcePath = path.join(root, 'app/src/main/java/org/openleaf/reader/EpubPageLayout.java');
const jar = path.join(root, 'app/libs/jsoup-1.24.1.jar');
const output = fs.mkdtempSync(path.join(root, 'tmp/epub-bootstrap-validation-'));
const source = fs.readFileSync(sourcePath, 'utf8');
function execute(command, args) {
  const run = cp.spawnSync(command, args, {cwd:root,encoding:'utf8',windowsHide:true,timeout:60000});
  if (run.error) throw run.error;
  assert.equal(run.status, 0, command + ' failed: ' + run.stderr);
  return run.stdout;
}
function zipSource(zipPath) {
  const bytes = fs.readFileSync(zipPath);
  let end = bytes.length - 22;
  while (end >= Math.max(0, bytes.length - 65557) && bytes.readUInt32LE(end) !== 0x06054b50) end--;
  assert.ok(end >= 0, 'ZIP end record exists');
  let cursor = bytes.readUInt32LE(end + 16);
  const count = bytes.readUInt16LE(end + 10);
  for (let index=0; index<count; index++) {
    assert.equal(bytes.readUInt32LE(cursor), 0x02014b50);
    const nameLength = bytes.readUInt16LE(cursor+28);
    const name = bytes.subarray(cursor+46,cursor+46+nameLength).toString('utf8');
    if (name.replaceAll('\\','/').endsWith('EpubPageLayout.java')) {
      const method = bytes.readUInt16LE(cursor+10), size=bytes.readUInt32LE(cursor+20);
      const local = bytes.readUInt32LE(cursor+42);
      const start=local+30+bytes.readUInt16LE(local+26)+bytes.readUInt16LE(local+28);
      const compressed=bytes.subarray(start,start+size);
      assert.ok(method===0 || method===8, 'supported ZIP compression');
      return (method===8?zlib.inflateRawSync(compressed):compressed).toString('utf8');
    }
    cursor += 46+nameLength+bytes.readUInt16LE(cursor+30)+bytes.readUInt16LE(cursor+32);
  }
  throw Error('EpubPageLayout.java missing from ZIP');
}
function compileBootstrap(label, javaSource) {
  const directory=path.join(output,label);fs.mkdirSync(directory,{recursive:true});
  const javaFile=path.join(directory,'EpubPageLayout.java');
  const probe=path.join(directory,'BootstrapProbe.java');
  fs.writeFileSync(javaFile,javaSource);
  fs.writeFileSync(probe,'package org.openleaf.reader; public class BootstrapProbe { public static void main(String[] args) { System.out.print(EpubPageLayout.bootstrap(Boolean.parseBoolean(args[0]),Boolean.parseBoolean(args[1]),1)); } }');
  execute('javac',['-encoding','UTF-8','-cp',jar,'-d',directory,javaFile,probe]);
  return (paged,image) => execute('java',['-Dfile.encoding=UTF-8','-cp',directory+path.delimiter+jar,'org.openleaf.reader.BootstrapProbe',String(paged),String(image)]);
}
function fakeDom(pageCount) {
  const sandbox=vm.createContext({});sandbox.window=sandbox;sandbox.scrollX=0;sandbox.scrollY=0;
  sandbox.scrollTo=(x,y)=>{sandbox.scrollX=x;sandbox.scrollY=y;};
  const content={clientWidth:400,clientHeight:560,style:{},querySelector:()=>null,querySelectorAll:()=>[]};
  sandbox.document={getElementById:()=>content,documentElement:{clientWidth:400,clientHeight:600},body:{clientWidth:400,clientHeight:600},scrollingElement:{scrollWidth:400*pageCount}};
  sandbox.getComputedStyle=()=>({lineHeight:'32px',columnWidth:'400px',paddingLeft:'0px',paddingRight:'0px',paddingTop:'0px',paddingBottom:'0px'});
  return sandbox;
}
const current = compileBootstrap('current',source);
for (const paged of [true,false]) for (const image of [true,false]) {
  const javascript=current(paged,image);
  new vm.Script(javascript);
  fs.writeFileSync(path.join(output,`bootstrap-${paged}-${image}.js`),javascript);
  const context=fakeDom(3);
  const metrics=vm.runInContext(javascript,context);
  assert.equal(JSON.stringify(metrics),paged&&!image?'[0,3]':'[0,1]');
  assert.equal(vm.runInContext('typeof window.__openleafReader.turn',context),'function');
  if (paged&&!image) {
    assert.equal(JSON.stringify(vm.runInContext('window.__openleafReader.turn(1)',context)),'[1,3]');
    assert.equal(JSON.stringify(vm.runInContext('window.__openleafReader.turn(1)',context)),'[2,3]');
    assert.equal(vm.runInContext('window.__openleafReader.turn(1)',context),false);
    assert.equal(JSON.stringify(vm.runInContext('window.__openleafReader.turn(-1)',context)),'[1,3]');
  } else {
    assert.equal(vm.runInContext('window.__openleafReader.turn(1)',context),false);
    assert.equal(vm.runInContext('window.__openleafReader.turn(-1)',context),false);
  }
  console.log(`PASS actual javac bootstrap paged=${paged} image=${image}: syntax, object installation, turn boundaries`);
}
const beforeIndex=process.argv.indexOf('--before');
if (beforeIndex>=0) {
  const beforeSource=zipSource(path.resolve(root,process.argv[beforeIndex+1]));
  const before=compileBootstrap('before',beforeSource);
  const javascript=before(true,true);
  fs.writeFileSync(path.join(output,'bootstrap-before.js'),javascript);
  assert.throws(()=>new vm.Script(javascript),SyntaxError);
  console.log('PASS original backup actual javac bootstrap reproduces SyntaxError');
}
console.log('PASS isolated regression; mock DOM does not validate Chromium layout, Android touch delivery, or window focus');
console.log('ARTIFACTS '+output);
