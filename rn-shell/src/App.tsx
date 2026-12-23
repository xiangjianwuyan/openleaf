import React, {useEffect, useState} from 'react';
import {AppState, Pressable, StyleSheet, Text, View} from 'react-native';
import {TABS, type TabId} from './components/Chrome';
import MiniPlayer from './components/MiniPlayer';
import Icon from './components/Icon';
import {PlaybackProvider} from './library';
import OpenLeafNativeModule from './specs/OpenLeafNativeModule';
import {RADIUS, safeNativeCall, SettingsProvider, SPACE, TYPE, useSettings} from './theme';
import ShelfScreen from './screens/ShelfScreen';
import ExploreScreen from './screens/ExploreScreen';
import MediaScreen from './screens/MediaScreen';
import MineScreen from './screens/MineScreen';

function Shell(): React.JSX.Element {
  const [tab, setTab] = useState<TabId>('shelf');
  const {palette: p} = useSettings();

  // RN no longer sets the Android status bar background. Apply both bars to the current window.
  useEffect(() => {
    const apply = () => safeNativeCall(() => OpenLeafNativeModule.setShellBackground(p.paper), undefined);
    apply();
    const subscription = AppState.addEventListener('change', state => {
      if (state === 'active') apply();
    });
    return () => subscription.remove();
  }, [p.paper]);

  return (
    <View style={[styles.app, {backgroundColor: p.paper}]}>
      <View style={styles.content}>
        {tab === 'shelf' && <ShelfScreen />}
        {tab === 'explore' && <ExploreScreen />}
        {tab === 'media' && <MediaScreen />}
        {tab === 'mine' && <MineScreen />}
      </View>
      <MiniPlayer />
      {/* 素笺底部导航：白底细线，激活项为 accent-soft 胶囊 + accent 文字 */}
      <View style={[styles.bottomNav, {backgroundColor: p.card, borderTopColor: p.line}]}>
        {TABS.map(t => {
          const active = tab === t.id;
          return (
            <Pressable
              key={t.id}
              accessibilityRole="tab"
              accessibilityLabel={t.label}
              accessibilityState={{selected: active}}
              onPress={() => setTab(t.id)}
              style={styles.navBtn}
            >
              <View style={[styles.navPill, {backgroundColor: active ? p.accentSoft : 'transparent'}]}>
                <Icon name={t.icon} size={20} color={active ? p.cloth : p.muted} />
              </View>
              <Text style={[styles.navLabel, {color: active ? p.cloth : p.muted, fontWeight: active ? '600' : '400'}]}>{t.label}</Text>
            </Pressable>
          );
        })}
      </View>
    </View>
  );
}

export default function App(): React.JSX.Element {
  return (
    <SettingsProvider>
      <PlaybackProvider>
        <Shell />
      </PlaybackProvider>
    </SettingsProvider>
  );
}

const styles = StyleSheet.create({
  app: {flex: 1},
  content: {flex: 1},
  bottomNav: {flexDirection: 'row', borderTopWidth: 1, paddingHorizontal: SPACE.sm, paddingTop: SPACE.sm, paddingBottom: SPACE.md},
  navBtn: {flex: 1, alignItems: 'center', justifyContent: 'center', minHeight: 52, gap: SPACE.xxs},
  navPill: {width: 56, height: 28, borderRadius: RADIUS.large, alignItems: 'center', justifyContent: 'center'},
  navIcon: {fontSize: TYPE.titleSmall},
  navLabel: {fontSize: TYPE.caption},
});
