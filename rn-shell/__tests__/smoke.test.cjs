const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.resolve(__dirname, '../..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
test('RN shell has entry, spec and four screens', () => {
  for (const p of [
    'rn-shell/index.js',
    'rn-shell/src/specs/OpenLeafNativeModule.ts',
    'rn-shell/src/native.ts',
    'rn-shell/src/App.tsx',
    'rn-shell/src/theme.tsx',
    'rn-shell/src/components/Chrome.tsx',
    'rn-shell/src/screens/ShelfScreen.tsx',
    'rn-shell/src/screens/ExploreScreen.tsx',
    'rn-shell/src/screens/MediaScreen.tsx',
    'rn-shell/src/screens/MineScreen.tsx',
  ]) {
    assert.ok(fs.existsSync(path.join(root, p)), `missing ${p}`);
  }
});
test('native manifests declare launch shell', () => {
  assert.match(read('app/src/main/AndroidManifest.xml'), /RnShellActivity/);
});
test('prebuilt Android AARs match the installed React Native and its Hermes engine', () => {
  const gradle = read('app/build.gradle');
  const rn = JSON.parse(read('node_modules/react-native/package.json')).version;
  const hermes = read('node_modules/react-native/sdks/hermes-engine/version.properties')
    .match(/^HERMES_VERSION_NAME=(\S+)/m)[1];
  assert.ok(gradle.includes(`'com.facebook.react:react-android:${rn}'`), `expected React Native ${rn}`);
  assert.ok(gradle.includes(`'com.facebook.hermes:hermes-android:${hermes}'`), `expected Hermes ${hermes}`);
});
test('RN 0.88 Android host uses ReactHost and keeps the brownfield packages', () => {
  const application = read('app/src/main/java/org/openleaf/reader/OpenLeafApplication.kt');
  assert.match(application, /override val reactHost: ReactHost by lazy/);
  assert.match(application, /getDefaultReactHost\(/);
  assert.match(application, /MainReactPackage\(\)/);
  assert.match(application, /OpenLeafNativePackage\(\)/);
  assert.match(application, /SoLoader\.init\(this, OpenSourceMergedSoMapping\)\s+DefaultNewArchitectureEntryPoint\.load\(\)/);
  assert.doesNotMatch(application, /ReactNativeHost|reactNativeHost/);

  const activity = read('app/src/main/java/org/openleaf/reader/RnShellActivity.kt');
  assert.match(activity, /DefaultReactActivityDelegate\(this, mainComponentName\)/);
  assert.match(activity, /reactHost\.currentReactContext/);
  assert.match(activity, /getChildAt\(0\)\?\.isSaveFromParentEnabled = false/);
  assert.doesNotMatch(activity, /ReactRootView|reactInstanceManager/);

  const nativePackage = read('app/src/main/java/org/openleaf/reader/OpenLeafNativePackage.kt');
  const nativeModule = read('app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt');
  const spec = read('rn-shell/src/specs/OpenLeafNativeModule.ts');
  assert.match(nativePackage, /: ReactPackage/);
  assert.match(nativeModule, /override fun getName\(\): String = NAME/);
  assert.match(nativeModule, /const val NAME = "OpenLeafNativeModule"/);
  assert.match(spec, /TurboModuleRegistry\.getEnforcing<Spec>\('OpenLeafNativeModule'\)/);
});
test('native openNative whitelist covers every screen exposed by RN entry points', () => {
  const bridge = read('app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt');
  const screens = read('rn-shell/src/specs/OpenLeafNativeModule.ts');
  const union = [
    'shelf', 'bookDetail', 'bookSearch', 'deleteBook', 'textEditor', 'folderImport',
    'organize', 'localFiles', 'backup', 'ideas', 'stats', 'jobs', 'settings',
    'mediaSources', 'legado', 'catalog', 'web', 'extensionPack', 'tts',
    'localMusic', 'audioPlayer', 'video', 'downloadedVideos', 'videoFolders',
  ];
  for (const s of union) {
    assert.match(screens, new RegExp(`'${s}'`), `spec missing screen ${s}`);
    assert.match(bridge, new RegExp(`"${s}"`), `bridge missing screen ${s}`);
  }
});
test('audio empty state stays audio-only and keeps music and TTS paths', () => {
  const media = read('rn-shell/src/screens/MediaScreen.tsx');
  const audioStart = media.indexOf("{tab === 'audio' ? <>");
  const audioEnd = media.indexOf("{tab === 'video' ? (", audioStart);
  const audioBlock = media.slice(audioStart, audioEnd);
  assert.doesNotMatch(audioBlock, /已下载视频|downloadedVideos/);
  assert.match(audioBlock, /styles\.audioEmpty/);
  assert.match(audioBlock, /accessibilityLabel="打开本地音乐库"[\s\S]*openNativeScreen\('localMusic'\)/);
  assert.match(audioBlock, /setTab\('tts'\)/);
  assert.match(audioBlock, /从书库开始朗读/);
  const headerStart = media.indexOf('<PageHeader');
  const header = media.slice(headerStart, media.indexOf('/>', headerStart));
  assert.match(header, /label: '添加音频'[\s\S]*openNativeScreen\('audioPlayer'\)/);
});

test('video sources share one panel, retain their distinct routes, and avoid a duplicate header action', () => {
  const media = read('rn-shell/src/screens/MediaScreen.tsx');
  const videoBlock = media.slice(media.indexOf("{tab === 'video' ? ("), media.indexOf("{isTts ? <>", media.indexOf("{tab === 'video' ? (")));
  assert.match(videoBlock, /styles\.videoEmpty/);
  assert.match(videoBlock, /styles\.videoSourcePanel/);
  assert.match(videoBlock, /视频来源/);
  assert.match(videoBlock, /设备文件夹[\s\S]*openNativeScreen\('videoFolders'\)/);
  assert.match(videoBlock, /离线下载[\s\S]*openNativeScreen\('downloadedVideos'\)/);
  assert.match(videoBlock, /选择单个视频[\s\S]*openNativeScreen\('video'\)/);
  const header = media.slice(media.indexOf('<PageHeader'), media.indexOf('/>', media.indexOf('<PageHeader')));
  assert.doesNotMatch(header, /tab === 'video'.*打开本机视频/);
  const bridge = read('app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt');
  assert.match(bridge, /"videoFolders" -> MediaSourceActivity\.videoFoldersIntent\(activity\)/);
});

test('Media current-track locator is distinct from queue membership', () => {
  const media = read('rn-shell/src/screens/MediaScreen.tsx');
  assert.match(media, /定位在播/);
  assert.match(media, /resolveMusicLocatorState\(/);
  assert.match(media, /getPlayback\(\), playback\)\?\.audio\?\.uri/);
  assert.doesNotMatch(media, /locateInQueue|定位 .*到播放队列/);
  assert.match(media, /onPress=\{\(\) => setQueueUris\(list => list\.includes\(t\.uri\)/);
  const service = read('app/src/main/java/org/openleaf/reader/OpenLeafMediaService.java');
  assert.match(service, /selectedUri = mediaItem == null \? "" : uri/);
  const bridge = read('app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt');
  assert.match(bridge, /selectedUriSnapshot\(\)/);
});

test('video entries use distinct native factory intents; organize carries bookIds', () => {
  const bridge = read('app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt');
  assert.match(bridge, /MediaSourceActivity\.localVideoIntent\(/);
  assert.match(bridge, /MediaSourceActivity\.downloadedVideosIntent\(/);
  assert.match(bridge, /putStringArrayListExtra\("bookIds"/);
});
test('grip and motion persist through SharedPreferences; theme settings partial-write', () => {
  const bridge = read('app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt');
  assert.match(bridge, /openleaf_grip/);
  assert.match(bridge, /openleaf_motion/);
  const theme = read('rn-shell/src/theme.tsx');
  assert.match(theme, /setSettings\(\{\s*\[key\]/);
});
test('reader settings open on current activity and never route to legacy shelf', () => {
  const bridge = read('app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt');
  const settingsBranch = bridge.slice(bridge.indexOf('if (screen == "settings")'), bridge.indexOf('val target = when (screen)'));
  assert.match(settingsBranch, /runOnUiThread/);
  assert.match(settingsBranch, /ReaderSettingsUi\.showHome/);
  assert.doesNotMatch(settingsBranch, /startActivity|MainActivity/);
  assert.doesNotMatch(bridge, /"shelf", "settings"\s*->/);
  const settings = read('app/src/main/java/org/openleaf/reader/ReaderSettingsUi.java');
  for (const label of ['段距', '页边距', '字距', '简繁转换', '亮度']) assert.ok(settings.includes(label));
  assert.match(bridge, /OpenLeafSettingsChanged/);
  assert.match(read('rn-shell/src/theme.tsx'), /addListener\('OpenLeafSettingsChanged'/);
});

test('failed shelf reads never show the empty-library onboarding card', () => {
  const shelf = read('rn-shell/src/screens/ShelfScreen.tsx');
  assert.match(shelf, /!loading && !error && books\.length === 0/);
  const bridge = read('app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt');
  assert.match(bridge, /private val LIBRARY_READS = java\.util\.concurrent\.ThreadPoolExecutor\(\s*2, 2,/);
});

test('shelf empty-state copy stays accurate without active filters', () => {
  const shelf = read('rn-shell/src/screens/ShelfScreen.tsx');
  assert.match(shelf, /<Notice tone="warn">当前列表为空，可切换分类或调整筛选条件后再试。<\/Notice>/);
  assert.doesNotMatch(shelf, /没有符合条件的书，试试清除筛选/);
});

test('shelf tools stay visible and import routes are consolidated', () => {
  const shelf = read('rn-shell/src/screens/ShelfScreen.tsx');
  const headerStart = shelf.indexOf('<PageHeader');
  const header = shelf.slice(headerStart, shelf.indexOf('/>', headerStart));
  assert.match(header, /label: '导入书籍'/);
  const toolbarStart = shelf.indexOf('<View style={[styles.toolCard');
  const toolbar = shelf.slice(toolbarStart, shelf.indexOf('{message ? <Notice>', toolbarStart));
  assert.match(toolbar, /打开书库管理/);
  assert.match(toolbar, /setOpsOpen\(true\)/);
  assert.doesNotMatch(toolbar, /导入书籍菜单|FilePlus2/);
  assert.doesNotMatch(toolbar, /showImportGuide|books\.length > 0/);
  const emptyStart = shelf.indexOf('style={[styles.emptyCard');
  const emptyCard = shelf.slice(emptyStart, shelf.indexOf('</View>', emptyStart));
  assert.match(emptyCard, /书库还是空的[\s\S]*导入第一本书[\s\S]*setImportMenuOpen\(true\)/);
  const opsStart = shelf.indexOf('<Sheet visible={opsOpen');
  const ops = shelf.slice(opsStart, shelf.indexOf('<Sheet visible={fmtOpen', opsStart));
  assert.doesNotMatch(ops, /title="导入本机书籍"/);
  assert.match(ops, /title="扫描大文件"[\s\S]*title="本地文件"[\s\S]*title="新建文件夹"/);
  assert.match(shelf, /从本地文件、文件夹或在线书源导入第一本书/);
});

test('import menu preserves six distinct capabilities without duplicate catalog routes', () => {
  const shelf = read('rn-shell/src/screens/ShelfScreen.tsx');
  const menu = shelf.slice(shelf.indexOf('function ImportMenuSheet('), shelf.indexOf('function PasteTextSheet('));
  const routes = [...menu.matchAll(/<ActionRow[^>]*onPress=\{(\w+)\}/g)].map(match => match[1]);
  assert.deepEqual(routes, ['onPickFiles', 'onPickFolder', 'onPasteText', 'onWeb', 'onLegado', 'onCatalog']);
});

test('application version metadata agrees and runtime labels use the installed version', () => {
  const gradle = read('app/build.gradle');
  const version = gradle.match(/versionName '([^']+)'/)[1];
  const versionCode = Number(gradle.match(/versionCode (\d+)/)[1]);
  const pkg = JSON.parse(read('package.json'));
  const lock = JSON.parse(read('package-lock.json'));
  assert.equal(pkg.version, version);
  assert.equal(lock.version, version);
  assert.equal(lock.packages[''].version, version);
  assert.equal(version, '0.72.0');
  assert.equal(versionCode, 84);
  assert.match(read('app/src/main/java/org/openleaf/reader/OpenLeafNativeModule.kt'), /fun appVersion\(\): String = BuildConfig\.VERSION_NAME/);
  assert.match(read('rn-shell/src/screens/MineScreen.tsx'), /OpenLeafNativeModule\.appVersion\(\)/);
  assert.match(read('app/src/main/java/org/openleaf/reader/VeneraSources.java'), /"OpenLeaf\/" \+ BuildConfig\.VERSION_NAME/);
});

test('no fake file:// import hint; comic form sends only real IDs', () => {
  const explore = read('rn-shell/src/screens/ExploreScreen.tsx');
  assert.doesNotMatch(explore, /content:\/\/ 或 file:\/\//);
  assert.doesNotMatch(explore, /coverUrl/);
});

test('explore screen removes misplaced local-import forms and drives discovery from sources', () => {
  const explore = read('rn-shell/src/screens/ExploreScreen.tsx');
  assert.doesNotMatch(explore, /本机入库|导入本地书籍|漫画源缓存入库/);
  assert.match(explore, /listExploreParts/);
  assert.match(explore, /loadExplorePart/);
  assert.match(explore, /上一页/);
  assert.match(explore, /下一页/);
  assert.match(explore, /聚合搜索/);
  assert.match(explore, /加入书架/);
});
test('small storage values use B and KB instead of rounding to 0.0 MB', () => {
  const mine = read('rn-shell/src/screens/MineScreen.tsx');
  assert.match(mine, /if \(n < 1024\) return \[String\(Math\.round\(n\)\), 'B'\]/);
  assert.match(mine, /if \(Number\(kbLabel\) < 1024\) return \[kbLabel, 'KB'\]/);
  assert.match(mine, /const \[value, unit\] = splitBytes\(n\)/);
});
