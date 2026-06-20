import React, {useMemo, useState} from 'react';
import {Alert, ScrollView, Text, TextInput, TouchableOpacity, View} from 'react-native';
import {
  FieldNode,
  type ExportResult,
  formatDate,
  messageFrom,
  requestCameraPermission,
  requestLocationPermission,
} from '../../utils/fieldNode';
import {makeSaluteStyles} from './saluteStyles';
import SaluteVoiceButton from './SaluteVoiceButton';
import {emptySaluteDraft, saluteToFieldReport, type SaluteDraft} from './saluteTypes';

type SaluteField = {
  key: 'size' | 'activity' | 'location' | 'unit' | 'time_observed' | 'equipment';
  label: string;
  placeholder: string;
};

const SALUTE_FIELDS: SaluteField[] = [
  {key: 'size', label: 'Size', placeholder: 'How many?'},
  {key: 'activity', label: 'Activity', placeholder: 'What are they doing?'},
  {key: 'location', label: 'Location', placeholder: 'Where?'},
  {key: 'unit', label: 'Unit', placeholder: 'Who?'},
  {key: 'time_observed', label: 'Time', placeholder: 'When?'},
  {key: 'equipment', label: 'Equipment', placeholder: 'What equipment?'},
];

type Props = {
  dark: boolean;
  initialDraft: SaluteDraft;
  onDraftChange: (draft: SaluteDraft) => void;
  onSaved: (reportId: string, exportResult: ExportResult) => Promise<void>;
  onBeforeVoice: () => void;
  onBeforePhoto: () => void;
  onNativeIntentFailed: () => void;
  onClose: () => void;
};

export default function SaluteWizard({
  dark,
  initialDraft,
  onDraftChange,
  onSaved,
  onBeforeVoice,
  onBeforePhoto,
  onNativeIntentFailed,
}: Props): React.JSX.Element {
  const styles = useMemo(() => makeSaluteStyles(dark), [dark]);
  const [draft, setDraft] = useState<SaluteDraft>(initialDraft);
  const [loading, setLoading] = useState(false);

  function updateDraft(patch: Partial<SaluteDraft>) {
    setDraft(current => {
      const next = {...current, ...patch};
      onDraftChange(next);
      return next;
    });
  }

  async function captureGps() {
    const granted = await requestLocationPermission();
    if (!granted) {
      Alert.alert('Location blocked', 'Location permission is required to capture coordinates.');
      return;
    }
    setLoading(true);
    try {
      const location = await FieldNode.captureLocation();
      updateDraft({
        latitude: location.latitude,
        longitude: location.longitude,
      });
    } catch (error) {
      Alert.alert('GPS unavailable', messageFrom(error));
    } finally {
      setLoading(false);
    }
  }

  async function takePhoto() {
    const granted = await requestCameraPermission();
    if (!granted) {
      Alert.alert('Camera blocked', 'Camera permission is required to take a report photo.');
      return;
    }
    setLoading(true);
    try {
      onBeforePhoto();
      const filename = await FieldNode.takePhoto({
        latitude: draft.latitude,
        longitude: draft.longitude,
      });
      updateDraft({photos: [...draft.photos, filename]});
      Alert.alert('Photo attached', `${filename} was added to this report.`);
    } catch (error) {
      onNativeIntentFailed();
      Alert.alert('Photo not attached', messageFrom(error));
    } finally {
      setLoading(false);
    }
  }

  async function saveReport() {
    if (!draft.size.trim() && !draft.activity.trim()) {
      Alert.alert('Report incomplete', 'Enter the size or activity before saving this SALUTE report.');
      return;
    }

    setLoading(true);
    try {
      const report = saluteToFieldReport({
        ...draft,
        timestamp: draft.timestamp || new Date().toISOString(),
      });
      await FieldNode.saveReport(report);
      const exportResult = await FieldNode.exportReport(report.report_id);
      await onSaved(report.report_id, exportResult);
    } catch (error) {
      Alert.alert('Save failed', messageFrom(error));
    } finally {
      setLoading(false);
    }
  }

  return (
    <ScrollView contentContainerStyle={styles.form} keyboardShouldPersistTaps="handled">
      <Text style={styles.sectionTitle}>SALUTE Report</Text>
      <Readonly label="Report ID" value={draft.report_id} styles={styles} />
      <Readonly label="Date/Time" value={formatDate(draft.timestamp)} styles={styles} />

      {SALUTE_FIELDS.map(field => (
        <View key={field.key}>
          <Label text={field.label} styles={styles} />
          <View style={styles.inputRow}>
            <TextInput
              style={styles.input}
              value={draft[field.key]}
              onChangeText={value => updateDraft({[field.key]: value})}
              placeholder={field.placeholder}
              placeholderTextColor={dark ? '#87919b' : '#68737d'}
            />
            <SaluteVoiceButton
              onResult={value => updateDraft({[field.key]: value})}
              styles={styles}
              onBeforeVoice={onBeforeVoice}
              onVoiceIntentFailed={onNativeIntentFailed}
            />
          </View>
        </View>
      ))}

      <Label text="GPS Coordinates" styles={styles} />
      <View style={styles.coordinateBox}>
        <Text style={styles.coordinateText}>
          {draft.latitude != null && draft.longitude != null
            ? `${draft.latitude.toFixed(5)}, ${draft.longitude.toFixed(5)}`
            : 'No coordinates captured'}
        </Text>
        <TouchableOpacity style={styles.secondaryButton} onPress={captureGps} disabled={loading}>
          <Text style={styles.secondaryText}>Capture GPS</Text>
        </TouchableOpacity>
      </View>

      <Label text="Photo Attachment" styles={styles} />
      <TouchableOpacity style={styles.secondaryButton} onPress={takePhoto} disabled={loading}>
        <Text style={styles.secondaryText}>{loading ? 'Camera...' : 'Take Photo'}</Text>
      </TouchableOpacity>
      {draft.photos.map(photo => (
        <View style={styles.photoRow} key={photo}>
          <Text style={styles.photoText}>{photo}</Text>
          <TouchableOpacity
            onPress={() => updateDraft({photos: draft.photos.filter(item => item !== photo)})}>
            <Text style={styles.removeText}>Remove</Text>
          </TouchableOpacity>
        </View>
      ))}

      <TouchableOpacity style={styles.bigButton} onPress={saveReport} disabled={loading}>
        <Text style={styles.bigButtonText}>{loading ? 'Saving...' : 'Save Report'}</Text>
      </TouchableOpacity>
    </ScrollView>
  );
}

function Label({text, styles}: {text: string; styles: ReturnType<typeof makeSaluteStyles>}) {
  return <Text style={styles.label}>{text}</Text>;
}

function Readonly({
  label,
  value,
  styles,
}: {
  label: string;
  value: string;
  styles: ReturnType<typeof makeSaluteStyles>;
}) {
  return (
    <View style={styles.readonly}>
      <Text style={styles.readonlyLabel}>{label}</Text>
      <Text style={styles.readonlyValue}>{value}</Text>
    </View>
  );
}

export async function createSaluteDraft(): Promise<SaluteDraft> {
  const reportId = await FieldNode.getNextSaluteReportId();
  return emptySaluteDraft(reportId);
}
