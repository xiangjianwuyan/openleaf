const {getDefaultConfig, mergeConfig} = require('@react-native/metro-config');
module.exports = mergeConfig(getDefaultConfig(__dirname), {
  resolver: {sourceExts: ['ts', 'tsx', 'js', 'jsx', 'json']},
});
