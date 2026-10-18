import React, {useMemo, useState} from 'react';
import {ScrollView, StyleSheet, Text, TouchableOpacity, View} from 'react-native';
import {REFERENCE_GUIDES, type ReferenceGuide} from '../reference/referenceGuides';

type ReferenceStyles = ReturnType<typeof makeReferenceStyles>;

function renderInlineText(line: string, baseStyle: object, boldStyle: object, keyPrefix: string) {
  const parts = line.split(/(\*\*[^*]+\*\*)/g).filter(Boolean);
  if (parts.length === 1) {
    return <Text style={baseStyle}>{line}</Text>;
  }

  return (
    <Text style={baseStyle}>
      {parts.map((part, index) => {
        const bold = part.startsWith('**') && part.endsWith('**');
        const text = bold ? part.slice(2, -2) : part;
        return (
          <Text key={`${keyPrefix}-${index}`} style={bold ? boldStyle : baseStyle}>
            {text}
          </Text>
        );
      })}
    </Text>
  );
}

function MarkdownBody({content, styles}: {content: string; styles: ReferenceStyles}) {
  const lines = content.split('\n');

  return (
    <View style={styles.markdownBody}>
      {lines.map((line, index) => {
        const trimmed = line.trim();

        if (!trimmed) {
          return <View key={`spacer-${index}`} style={styles.markdownSpacer} />;
        }

        if (trimmed.startsWith('### ')) {
          return (
            <Text key={`h3-${index}`} style={styles.markdownH3}>
              {trimmed.slice(4)}
            </Text>
          );
        }

        if (trimmed.startsWith('## ')) {
          return (
            <Text key={`h2-${index}`} style={styles.markdownH2}>
              {trimmed.slice(3)}
            </Text>
          );
        }

        if (trimmed.startsWith('# ')) {
          return (
            <Text key={`h1-${index}`} style={styles.markdownH1}>
              {trimmed.slice(2)}
            </Text>
          );
        }

        if (trimmed.startsWith('- ')) {
          return (
            <View key={`bullet-${index}`} style={styles.markdownBulletRow}>
              <Text style={styles.markdownBullet}>{'\u2022'}</Text>
              <View style={styles.markdownBulletText}>
                {renderInlineText(
                  trimmed.slice(2),
                  styles.markdownText,
                  styles.markdownBold,
                  `bullet-${index}`,
                )}
              </View>
            </View>
          );
        }

        return (
          <View key={`para-${index}`}>
            {renderInlineText(trimmed, styles.markdownText, styles.markdownBold, `para-${index}`)}
          </View>
        );
      })}
    </View>
  );
}

function GuideCard({
  guide,
  expanded,
  onToggle,
  styles,
}: {
  guide: ReferenceGuide;
  expanded: boolean;
  onToggle: () => void;
  styles: ReferenceStyles;
}) {
  return (
    <View style={styles.guideCard}>
      <TouchableOpacity style={styles.guideHeader} onPress={onToggle} activeOpacity={0.86}>
        <View style={styles.guideHeaderText}>
          <Text style={styles.guideTitle}>{guide.title}</Text>
          <Text style={styles.guideHint}>Offline reference</Text>
        </View>
        <Text style={styles.guideToggle}>{expanded ? 'Hide' : 'Read'}</Text>
      </TouchableOpacity>
      {expanded ? <MarkdownBody content={guide.content} styles={styles} /> : null}
    </View>
  );
}

export default function ReferenceScreen({dark}: {dark: boolean}) {
  const styles = useMemo(() => makeReferenceStyles(dark), [dark]);
  const [expandedId, setExpandedId] = useState<string | null>(null);

  function toggleGuide(id: string) {
    setExpandedId(current => (current === id ? null : id));
  }

  return (
    <ScrollView contentContainerStyle={styles.screen}>
      <Text style={styles.sectionTitle}>Reference Library</Text>
      <Text style={styles.intro}>
        Offline guides for reporting in the field. Tap a section to expand and read.
      </Text>
      {REFERENCE_GUIDES.map(guide => (
        <GuideCard
          key={guide.id}
          guide={guide}
          expanded={expandedId === guide.id}
          onToggle={() => toggleGuide(guide.id)}
          styles={styles}
        />
      ))}
    </ScrollView>
  );
}

function makeReferenceStyles(dark: boolean) {
  const colors = {
    background: dark ? '#090a0d' : '#f2f3f5',
    surface: dark ? '#14161b' : '#ffffff',
    text: dark ? '#f4f5f7' : '#15171c',
    muted: dark ? '#a3a8b0' : '#606672',
    border: dark ? '#30333b' : '#c9cdd3',
    accent: dark ? '#ff453f' : '#b91c1c',
  };

  return StyleSheet.create({
    screen: {padding: 18, paddingBottom: 34, gap: 12},
    sectionTitle: {color: colors.text, fontSize: 24, fontWeight: '800', marginBottom: 4},
    intro: {color: colors.muted, fontSize: 16, lineHeight: 24, marginBottom: 8},
    guideCard: {
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.border,
      backgroundColor: colors.surface,
      overflow: 'hidden',
    },
    guideHeader: {
      minHeight: 72,
      paddingHorizontal: 16,
      paddingVertical: 14,
      flexDirection: 'row',
      alignItems: 'center',
      gap: 12,
      borderLeftWidth: 5,
      borderLeftColor: colors.accent,
    },
    guideHeaderText: {flex: 1, gap: 4},
    guideTitle: {color: colors.text, fontSize: 20, fontWeight: '900'},
    guideHint: {color: colors.muted, fontSize: 14, fontWeight: '700'},
    guideToggle: {color: colors.accent, fontSize: 15, fontWeight: '800'},
    markdownBody: {paddingHorizontal: 16, paddingBottom: 18, gap: 2},
    markdownSpacer: {height: 10},
    markdownH1: {
      color: colors.text,
      fontSize: 22,
      fontWeight: '900',
      lineHeight: 30,
      marginTop: 4,
      marginBottom: 6,
    },
    markdownH2: {
      color: colors.text,
      fontSize: 19,
      fontWeight: '800',
      lineHeight: 27,
      marginTop: 12,
      marginBottom: 4,
    },
    markdownH3: {
      color: colors.text,
      fontSize: 17,
      fontWeight: '800',
      lineHeight: 24,
      marginTop: 10,
      marginBottom: 2,
    },
    markdownText: {color: colors.text, fontSize: 16, lineHeight: 24},
    markdownBold: {color: colors.text, fontSize: 16, lineHeight: 24, fontWeight: '800'},
    markdownBulletRow: {flexDirection: 'row', gap: 8, paddingLeft: 4, marginTop: 2},
    markdownBullet: {color: colors.accent, fontSize: 16, lineHeight: 24, fontWeight: '900'},
    markdownBulletText: {flex: 1},
  });
}
