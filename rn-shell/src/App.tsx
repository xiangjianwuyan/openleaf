import React, {useState} from 'react';
import {Pressable, StatusBar, StyleSheet, Text, View} from 'react-native';
import {TABS, type TabId} from './components/Chrome';
import MiniPlayer from './components/MiniPlayer';
import Icon from './components/Icon';
import {PlaybackProvider} from './library';
import {SettingsProvider, useSettings} from './theme';
import ShelfScreen from './screens/ShelfScreen';
import ExploreScreen from './screens/ExploreScreen';
import MediaScreen from './screens/MediaScreen';
import MineScreen from './screens/MineScreen';

function Shell(): React.JSX.Element {
  const [tab, setTab] = useState<TabId>('shelf');
  const {palette: p} = useSettings();

  return (
    <View style={[styles.app, {backgroundColor: p.paper}]}>
      <StatusBar barStyle={p.dark ? 'light-content' : 'dark-content'} backgroundColor={p.paper} />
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
  bottomNav: {flexDirection: 'row', borderTopWidth: 1, paddingHorizontal: 6, paddingTop: 6, paddingBottom: 8},
  navBtn: {flex: 1, alignItems: 'center', justifyContent: 'center', minHeight: 52, gap: 2},
  navPill: {width: 56, height: 28, borderRadius: 14, alignItems: 'center', justifyContent: 'center'},
  navIcon: {fontSize: 17},
  navLabel: {fontSize: 11},
});
