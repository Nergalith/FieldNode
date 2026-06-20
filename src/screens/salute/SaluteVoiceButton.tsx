import React, {useState} from 'react';
import {Alert, Text, TouchableOpacity} from 'react-native';
import {FieldNode, messageFrom, requestMicrophonePermission} from '../../utils/fieldNode';
import type {SaluteStyles} from './saluteStyles';

type Props = {
  onResult: (text: string) => void;
  styles: SaluteStyles;
  onBeforeVoice: () => void;
  onVoiceIntentFailed: () => void;
};

export default function SaluteVoiceButton({
  onResult,
  styles,
  onBeforeVoice,
  onVoiceIntentFailed,
}: Props): React.JSX.Element {
  const [listening, setListening] = useState(false);

  async function handlePress() {
    const granted = await requestMicrophonePermission();
    if (!granted) {
      Alert.alert('Microphone blocked', 'Microphone permission is required to use voice input.');
      return;
    }

    setListening(true);
    try {
      onBeforeVoice();
      const text = await FieldNode.startVoiceInput();
      onResult(text);
    } catch (error) {
      onVoiceIntentFailed();
      Alert.alert('Voice input failed', messageFrom(error));
    } finally {
      setListening(false);
    }
  }

  return (
    <TouchableOpacity
      style={[styles.voiceButton, listening && styles.voiceButtonActive]}
      onPress={handlePress}
      disabled={listening}
      activeOpacity={0.9}
      accessibilityRole="button"
      accessibilityLabel="Speak">
      <Text style={styles.voiceIcon}>{listening ? '...' : 'Mic'}</Text>
      <Text style={styles.voiceLabel}>Voice</Text>
    </TouchableOpacity>
  );
}
