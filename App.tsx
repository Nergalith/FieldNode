import React, {useEffect, useMemo, useRef, useState} from 'react';
import {
  Alert,
  AppState,
  DeviceEventEmitter,
  type AlertButton,
  type AppStateStatus,
  FlatList,
  Image,
  SafeAreaView,
  ScrollView,
  StatusBar,
  StyleSheet,
  Text,
  TextInput,
  TouchableOpacity,
  View,
} from 'react-native';
import {
  FieldNode,
  emptySaluteDetail,
  formatDate,
  hasSaluteDetail,
  isLegacySaluteReport,
  messageFrom,
  requestCameraPermission,
  requestLocationPermission,
  requestMicrophonePermission,
  type ExportResult,
  type FieldReport,
  type PhotoAttachment,
  type ReportType,
  type SaluteDetail,
} from './src/utils/fieldNode';
import ReferenceScreen from './src/components/ReferenceScreen';

type Screen =
  | 'home'
  | 'new'
  | 'saved'
  | 'export'
  | 'save_confirm'
  | 'reference'
  | 'settings'
  | 'erase_confirm_1'
  | 'erase_confirm_2';

const REPORT_TYPES: ReportType[] = ['Person', 'Vehicle', 'Activity', 'Infrastructure', 'Other'];

const RELIABILITIES = [
  {code: 'A', label: 'A - Very reliable', tip: 'The source often gives good information.', color: '#16a34a'},
  {code: 'B', label: 'B - Reliable', tip: 'The source is generally correct.', color: '#84cc16'},
  {code: 'C', label: 'C - Medium', tip: 'Useful information, but verify it.', color: '#eab308'},
  {code: 'D', label: 'D - Low', tip: 'The source may be wrong.', color: '#f97316'},
  {code: 'E', label: 'E - Not reliable', tip: 'Source is known as unreliable.', color: '#ef4444'},
  {code: 'F', label: 'F - Unknown', tip: 'Reliability is not known.', color: '#6b7280'},
] as const;

const SALUTE_FIELDS: {
  key: keyof SaluteDetail;
  label: string;
  placeholder: string;
}[] = [
  {key: 'size', label: 'Size', placeholder: 'How many?'},
  {key: 'activity', label: 'Activity', placeholder: 'What are they doing?'},
  {key: 'location', label: 'Location', placeholder: '600m east of CP Alpha'},
  {key: 'unit', label: 'Unit', placeholder: 'Who?'},
  {key: 'time_observed', label: 'Time', placeholder: 'When?'},
  {key: 'equipment', label: 'Equipment', placeholder: 'What equipment?'},
];

const NERGALITH_LOGO = require('./assets/nergalith-field-node-logo.png');

const emptyReport = (reportId = ''): FieldReport => ({
  report_id: reportId,
  observer: '',
  timestamp: new Date().toISOString(),
  latitude: null,
  longitude: null,
  location_description: '',
  type: 'Person',
  source_reliability: 'F',
  notes: '',
  operator_notes: '',
  source_statement: '',
  source_audio: [],
  photos: [],
  salute: emptySaluteDetail(),
});

function emptyPinState() {
  return {
    configured: false,
    unlocked: false,
    pin: '',
    confirmPin: '',
    error: '',
  };
}

function normalizeReport(report: FieldReport): FieldReport {
  return {
    ...emptyReport(report.report_id),
    ...report,
    source_reliability: report.source_reliability || 'F',
    location_description: report.location_description || '',
    operator_notes: report.operator_notes || '',
    source_statement: report.source_statement || '',
    source_audio: normalizeSourceAudio(report.source_audio),
    photos: normalizePhotos(report.photos),
    salute: {...emptySaluteDetail(), ...(report.salute || {})},
  };
}

function normalizePhotos(photos: unknown): PhotoAttachment[] {
  if (!Array.isArray(photos)) {
    return [];
  }
  return photos
    .map(photo => {
      if (typeof photo === 'string') {
        return {filename: photo, caption: ''};
      }
      if (photo && typeof photo === 'object') {
        const value = photo as Partial<PhotoAttachment>;
        return {
          filename: typeof value.filename === 'string' ? value.filename : '',
          caption: typeof value.caption === 'string' ? value.caption : '',
        };
      }
      return {filename: '', caption: ''};
    })
    .filter(photo => photo.filename.trim().length > 0);
}

function normalizeSourceAudio(value: unknown): string[] {
  if (typeof value === 'string') {
    return value.trim() ? [value] : [];
  }
  if (!Array.isArray(value)) {
    return [];
  }
  return value.filter((item): item is string => typeof item === 'string' && item.trim().length > 0);
}

function App(): React.JSX.Element {
  const [dark, setDark] = useState(true);
  const styles = useMemo(() => makeStyles(dark), [dark]);
  const [screen, setScreen] = useState<Screen>('home');
  const [reports, setReports] = useState<FieldReport[]>([]);
  const [draft, setDraft] = useState<FieldReport>(emptyReport());
  const [tacticalOpen, setTacticalOpen] = useState(false);
  const [lastSavedReportId, setLastSavedReportId] = useState<string | null>(null);
  const [lastExportResult, setLastExportResult] = useState<ExportResult | null>(null);
  const [pinState, setPinState] = useState(emptyPinState());
  const [draftPrompted, setDraftPrompted] = useState(false);
  const [photoCaption, setPhotoCaption] = useState('');
  const [loading, setLoading] = useState(false);
  const [recordingState, setRecordingState] = useState<'idle' | 'recording' | 'processing'>('idle');
  const recordingStateRef = useRef<'idle' | 'recording' | 'processing'>('idle');
  const suppressLockRef = useRef(false);

  useEffect(() => {
    async function boot() {
      try {
        await FieldNode.initialize();
        const themeMode = await FieldNode.getThemeMode();
        setDark(themeMode !== 'light');
        const pinConfigured = await FieldNode.isPinConfigured();
        setPinState(current => ({
          ...current,
          configured: pinConfigured,
          unlocked: !pinConfigured,
        }));
        await refreshReports();
      } catch (error) {
        Alert.alert('Startup error', messageFrom(error));
      }
    }

    boot();
  }, []);

  useEffect(() => {
    const subscription = AppState.addEventListener('change', (next: AppStateStatus) => {
      if (next === 'active') {
        suppressLockRef.current = false;
        return;
      }

      if ((next === 'background' || next === 'inactive') && !suppressLockRef.current) {
        setPinState(current =>
          current.configured
            ? {...current, unlocked: false, pin: '', confirmPin: '', error: ''}
            : current,
        );
      }
    });

    return () => subscription.remove();
  }, []);

  useEffect(() => {
    const subscription = DeviceEventEmitter.addListener(
      'FieldNodeSourceRecordingFailed',
      (event: {message?: string; filename?: string; audioPreserved?: boolean}) => {
        recordingStateRef.current = 'idle';
        setRecordingState('idle');
        if (event.audioPreserved && event.filename) {
          setDraft(current => ({
            ...current,
            source_audio: current.source_audio.includes(event.filename!)
              ? current.source_audio
              : [...current.source_audio, event.filename!],
          }));
        }
        Alert.alert(
          'Recording stopped',
          event.audioPreserved
            ? `${event.message || 'Recording failed.'}\n\nThe captured audio was preserved.`
            : event.message || 'Recording failed before usable audio was captured.',
        );
      },
    );
    return () => subscription.remove();
  }, []);

  useEffect(() => {
    if (!pinState.unlocked || draftPrompted) {
      return;
    }
    setDraftPrompted(true);
    promptForDraftResume().catch(error => Alert.alert('Draft error', messageFrom(error)));
  }, [draftPrompted, pinState.unlocked]);

  useEffect(() => {
    if (screen !== 'new' || !draft.report_id) {
      return;
    }
    const timeout = setTimeout(() => {
      FieldNode.saveDraft('REPORT', JSON.stringify(draft)).catch(() => undefined);
    }, 700);
    return () => clearTimeout(timeout);
  }, [draft, screen]);

  async function refreshReports() {
    const saved = await FieldNode.listReports();
    setReports(saved.map(normalizeReport));
  }

  async function promptForDraftResume() {
    const draftJson = await FieldNode.loadDraft('REPORT');
    if (!draftJson) {
      return;
    }

    const buttons: AlertButton[] = [
      {
        text: 'Resume Report',
        onPress: () => {
          try {
            const parsed = JSON.parse(draftJson) as FieldReport;
            const next = normalizeReport(parsed);
            setDraft(next);
            setPhotoCaption('');
            setTacticalOpen(hasSaluteDetail(next.salute));
            setScreen('new');
          } catch {
            Alert.alert('Draft error', 'The saved report draft could not be restored.');
          }
        },
      },
      {
        text: 'Discard',
        style: 'destructive' as const,
        onPress: () => FieldNode.clearDraft('REPORT').catch(() => undefined),
      },
    ];

    Alert.alert('Resume draft?', 'An unfinished report draft is saved on this device.', buttons);
  }

  async function unlockWithPin() {
    if (pinState.pin.length !== 4) {
      setPinState(current => ({...current, error: 'Enter the 4-digit PIN.'}));
      return;
    }

    try {
      const ok = await FieldNode.verifyPin(pinState.pin);
      setPinState(current => ({
        ...current,
        unlocked: ok,
        pin: ok ? '' : current.pin,
        error: ok ? '' : 'PIN did not match.',
      }));
    } catch (error) {
      setPinState(current => ({...current, error: messageFrom(error)}));
    }
  }

  async function createPin() {
    if (pinState.pin.length !== 4 || pinState.confirmPin.length !== 4) {
      setPinState(current => ({...current, error: 'Enter and confirm a 4-digit PIN.'}));
      return;
    }
    if (pinState.pin !== pinState.confirmPin) {
      setPinState(current => ({...current, error: 'PIN confirmation did not match.'}));
      return;
    }

    try {
      await FieldNode.setPin(pinState.pin);
      setPinState({
        configured: true,
        unlocked: true,
        pin: '',
        confirmPin: '',
        error: '',
      });
    } catch (error) {
      setPinState(current => ({...current, error: messageFrom(error)}));
    }
  }

  async function openNewReport() {
    try {
      const nextId = await FieldNode.getNextReportId();
      setDraft(emptyReport(nextId));
      setPhotoCaption('');
      setTacticalOpen(false);
      setScreen('new');
    } catch (error) {
      Alert.alert('Report error', messageFrom(error));
    }
  }

  function openEditReport(report: FieldReport) {
    if (isLegacySaluteReport(report)) {
      Alert.alert(
        'Legacy report',
        'Legacy SL reports from test builds are view-only. New reports use the unified FR form.',
      );
      return;
    }
    const next = normalizeReport(report);
    setDraft(next);
    setPhotoCaption('');
    setTacticalOpen(hasSaluteDetail(next.salute));
    setScreen('new');
  }

  function goHome() {
    if (recordingStateRef.current !== 'idle') {
      Alert.alert('Source audio in progress', 'Wait for recording and transcription to finish before leaving this report.');
      return;
    }
    setScreen('home');
  }

  function suppressPinForNativeIntent() {
    suppressLockRef.current = true;
  }

  function clearNativeIntentSuppression() {
    suppressLockRef.current = false;
  }

  async function setThemeMode(nextDark: boolean) {
    setDark(nextDark);
    try {
      await FieldNode.setThemeMode(nextDark ? 'dark' : 'light');
    } catch (error) {
      Alert.alert('Theme save failed', messageFrom(error));
    }
  }

  function updateSalute(key: keyof SaluteDetail, value: string) {
    setDraft(current => ({
      ...current,
      salute: {...current.salute, [key]: value},
    }));
  }

  async function startSourceRecording() {
    if (recordingStateRef.current !== 'idle') {
      return;
    }
    recordingStateRef.current = 'processing';
    setRecordingState('processing');
    const granted = await requestMicrophonePermission();
    if (!granted) {
      recordingStateRef.current = 'idle';
      setRecordingState('idle');
      Alert.alert('Microphone blocked', 'Microphone permission is required to use voice input.');
      return;
    }
    try {
      await FieldNode.startSourceRecording(draft.report_id);
      recordingStateRef.current = 'recording';
      setRecordingState('recording');
    } catch (error) {
      recordingStateRef.current = 'idle';
      setRecordingState('idle');
      Alert.alert('Recording failed', messageFrom(error));
    }
  }

  async function stopSourceRecording() {
    if (recordingStateRef.current !== 'recording') {
      return;
    }
    recordingStateRef.current = 'processing';
    setRecordingState('processing');
    try {
      const result = await FieldNode.stopSourceRecording();
      setDraft(current => ({
        ...current,
        source_statement: [current.source_statement.trim(), result.text.trim()].filter(Boolean).join(' '),
        source_audio: current.source_audio.includes(result.filename)
          ? current.source_audio
          : [...current.source_audio, result.filename],
      }));
      if (!result.transcriptionSucceeded) {
        Alert.alert(
          'Audio saved; transcription failed',
          result.warning || 'The original audio segment was preserved. You can type the statement manually.',
        );
      }
    } catch (error) {
      Alert.alert('Transcription failed', messageFrom(error));
    } finally {
      recordingStateRef.current = 'idle';
      setRecordingState('idle');
    }
  }

  async function saveReport() {
    if (recordingStateRef.current !== 'idle') {
      Alert.alert('Source audio in progress', 'Wait for recording and transcription to finish before saving this report.');
      return;
    }
    if (!draft.observer.trim()) {
      Alert.alert('Observer required', 'Enter an observer name before saving.');
      return;
    }
    setLoading(true);
    try {
      const report = {...draft, timestamp: draft.timestamp || new Date().toISOString()};
      await FieldNode.saveReport(report);
      const exportResult = await FieldNode.exportReport(report.report_id);
      await FieldNode.clearDraft('REPORT');
      await refreshReports();
      setLastSavedReportId(report.report_id);
      setLastExportResult(exportResult);
      setScreen('save_confirm');
    } catch (error) {
      Alert.alert('Save or export failed', messageFrom(error));
    } finally {
      setLoading(false);
    }
  }

  async function deleteReport(reportId: string) {
    Alert.alert('Delete report?', `Remove ${reportId} from this device?`, [
      {text: 'Cancel', style: 'cancel'},
      {
        text: 'Delete',
        style: 'destructive',
        onPress: async () => {
          try {
            await FieldNode.deleteReport(reportId);
            await refreshReports();
          } catch (error) {
            Alert.alert('Delete failed', messageFrom(error));
          }
        },
      },
    ]);
  }

  async function captureLocation() {
    const granted = await requestLocationPermission();
    if (!granted) {
      Alert.alert('Location blocked', 'Location permission is required to capture coordinates.');
      return;
    }
    setLoading(true);
    try {
      const location = await FieldNode.captureLocation();
      setDraft(current => ({
        ...current,
        latitude: location.latitude,
        longitude: location.longitude,
      }));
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
      suppressPinForNativeIntent();
      const filename = await FieldNode.takePhoto({
        latitude: draft.latitude,
        longitude: draft.longitude,
      });
      const caption = photoCaption.trim();
      setDraft(current => ({
        ...current,
        photos: [...current.photos, {filename, caption}],
      }));
      setPhotoCaption('');
      Alert.alert('Photo attached', `${filename} was added to this report.`);
    } catch (error) {
      clearNativeIntentSuppression();
      Alert.alert('Photo not attached', messageFrom(error));
    } finally {
      setLoading(false);
    }
  }

  async function exportReport(reportId: string) {
    setLoading(true);
    try {
      const exportResult = await FieldNode.exportReport(reportId);
      Alert.alert(
        'Export complete',
        `Saved ${exportResult.filename}\n${exportResult.reportId}/report.json\n${exportResult.photoCount} photo(s) inside ZIP.\n\n${exportResult.path}`,
        [
          {text: 'OK', style: 'cancel'},
          {text: 'Open Downloads', onPress: openExportsFolder},
          {text: 'Share', onPress: () => shareExport(exportResult)},
        ],
      );
    } catch (error) {
      Alert.alert('Export failed', messageFrom(error));
    } finally {
      setLoading(false);
    }
  }

  async function shareExport(exportResult: ExportResult) {
    try {
      await FieldNode.shareExport(exportResult.uri, exportResult.filename);
    } catch (error) {
      Alert.alert('Share failed', messageFrom(error));
    }
  }

  async function openExportsFolder() {
    try {
      await FieldNode.openExportsFolder();
    } catch (error) {
      Alert.alert('Open failed', messageFrom(error));
    }
  }

  async function eraseAllData() {
    setLoading(true);
    try {
      await FieldNode.eraseAllData();
      setReports([]);
      setDraft(emptyReport());
      setLastSavedReportId(null);
      setLastExportResult(null);
      setDraftPrompted(true);
      setDark(true);
      setScreen('home');
      setPinState({
        configured: false,
        unlocked: false,
        pin: '',
        confirmPin: '',
        error: '',
      });
    } catch (error) {
      Alert.alert('Erase failed', messageFrom(error));
      setScreen('settings');
    } finally {
      setLoading(false);
    }
  }

  const theme = {
    background: dark ? '#090a0d' : '#f2f3f5',
    bar: dark ? '#111318' : '#ffffff',
  };

  const headerSubtitle =
    screen === 'new'
      ? 'Unified report'
      : screen === 'saved'
        ? 'Saved reports'
        : screen === 'save_confirm'
          ? 'Saved report'
          : screen === 'reference'
            ? 'Reference'
            : screen === 'settings' || screen.startsWith('erase_')
              ? 'Settings'
              : 'Field Node v0.6.5';

  if (!pinState.unlocked) {
    return (
      <SafeAreaView style={[styles.safe, {backgroundColor: theme.background}]}>
        <StatusBar barStyle={dark ? 'light-content' : 'dark-content'} />
        <View style={styles.pinScreen}>
          <Image source={NERGALITH_LOGO} style={styles.pinLogo} resizeMode="contain" />
          <Text style={styles.appTitle}>Nergalith Field Node</Text>
          <Text style={styles.subtitle}>
            {pinState.configured ? 'Enter PIN to unlock' : 'Create a 4-digit PIN'}
          </Text>
          <TextInput
            style={styles.pinInput}
            value={pinState.pin}
            onChangeText={pin => setPinState(current => ({...current, pin: pin.replace(/\D/g, '').slice(0, 4)}))}
            keyboardType="number-pad"
            secureTextEntry
            maxLength={4}
            placeholder="PIN"
            placeholderTextColor={dark ? '#87919b' : '#68737d'}
          />
          {!pinState.configured ? (
            <TextInput
              style={styles.pinInput}
              value={pinState.confirmPin}
              onChangeText={confirmPin =>
                setPinState(current => ({
                  ...current,
                  confirmPin: confirmPin.replace(/\D/g, '').slice(0, 4),
                }))
              }
              keyboardType="number-pad"
              secureTextEntry
              maxLength={4}
              placeholder="Confirm PIN"
              placeholderTextColor={dark ? '#87919b' : '#68737d'}
            />
          ) : null}
          {pinState.error ? <Text style={styles.pinError}>{pinState.error}</Text> : null}
          <BigButton
            label={pinState.configured ? 'Unlock' : 'Create PIN'}
            onPress={pinState.configured ? unlockWithPin : createPin}
            styles={styles}
          />
        </View>
      </SafeAreaView>
    );
  }

  return (
    <SafeAreaView style={[styles.safe, {backgroundColor: theme.background}]}>
      <StatusBar barStyle={dark ? 'light-content' : 'dark-content'} />
      <View style={[styles.header, {backgroundColor: theme.bar}]}>
        {screen !== 'home' ? (
          <TouchableOpacity style={styles.backButton} onPress={goHome}>
            <Text style={styles.backText}>Back</Text>
          </TouchableOpacity>
        ) : null}
        <View style={styles.logoMark}>
          <Image source={NERGALITH_LOGO} style={styles.logoImage} resizeMode="contain" />
        </View>
        <View style={styles.titleBlock}>
          <Text style={styles.appTitle}>Nergalith Field Node</Text>
          <Text style={styles.subtitle}>{headerSubtitle}</Text>
        </View>
      </View>

      {screen === 'home' ? (
        <View style={styles.home}>
          <Text style={styles.versionText}>Field Node v0.6.5</Text>
          <View style={styles.tileGrid}>
            <MenuTile label="New Report" detail="Unified field report" onPress={openNewReport} styles={styles} />
            <MenuTile label="Saved Reports" detail={`View what you recorded - ${reports.length} stored`} onPress={() => setScreen('saved')} styles={styles} />
            <MenuTile label="Export" detail="Bundle reports for transfer" onPress={() => setScreen('export')} styles={styles} />
            <MenuTile label="Reference" detail="Offline reporting guides" onPress={() => setScreen('reference')} styles={styles} />
            <MenuTile label="Settings" detail="Device mode" onPress={() => setScreen('settings')} styles={styles} />
          </View>
        </View>
      ) : null}

      {screen === 'new' ? (
        <ScrollView contentContainerStyle={styles.form}>
          <Text style={styles.sectionTitle}>
            {reports.some(report => report.report_id === draft.report_id) ? 'Edit Report' : 'New Report'}
          </Text>
          <Readonly label="Report ID" value={draft.report_id} styles={styles} />
          <Readonly label="Date/Time" value={formatDate(draft.timestamp)} styles={styles} />
          <Label text="Observer Name" styles={styles} />
          <TextInput
            style={styles.input}
            value={draft.observer}
            onChangeText={observer => setDraft(current => ({...current, observer}))}
            placeholder="Checkpoint Alpha"
            placeholderTextColor={dark ? '#87919b' : '#68737d'}
          />
          <Label text="Report Type" styles={styles} />
          <View style={styles.typeGrid}>
            {REPORT_TYPES.map(type => (
              <TouchableOpacity
                key={type}
                style={[styles.typeButton, draft.type === type && styles.typeSelected]}
                onPress={() => setDraft(current => ({...current, type}))}>
                <Text style={[styles.typeText, draft.type === type && styles.typeTextSelected]}>
                  {type}
                </Text>
              </TouchableOpacity>
            ))}
          </View>
          <Label text="Location Description" styles={styles} />
          <TextInput
            style={styles.input}
            value={draft.location_description}
            onChangeText={location_description =>
              setDraft(current => ({...current, location_description}))
            }
            placeholder="Two men near Burger King on Lanshire Road"
            placeholderTextColor={dark ? '#87919b' : '#68737d'}
          />
          <Label text="Source Reliability" styles={styles} />
          <View style={styles.reliabilityGrid}>
            {RELIABILITIES.map(reliability => {
              const selected = draft.source_reliability === reliability.code;
              return (
                <TouchableOpacity
                  key={reliability.code}
                  style={[
                    styles.reliabilityButton,
                    {backgroundColor: reliability.color},
                    selected && styles.reliabilitySelected,
                  ]}
                  onPress={() =>
                    setDraft(current => ({...current, source_reliability: reliability.code}))
                  }
                  activeOpacity={0.86}>
                  <Text style={styles.reliabilityCode}>{reliability.code}</Text>
                </TouchableOpacity>
              );
            })}
          </View>
          {(() => {
            const selected =
              RELIABILITIES.find(item => item.code === draft.source_reliability) ??
              RELIABILITIES[RELIABILITIES.length - 1];
            return (
              <Text style={styles.reliabilityHelp}>
                {selected.label} - {selected.tip}
              </Text>
            );
          })()}
          {draft.notes ? (
            <>
              <Label text="Legacy Notes" styles={styles} />
              <TextInput
                style={[styles.input, styles.notes]}
                value={draft.notes}
                multiline
                editable={false}
                textAlignVertical="top"
              />
            </>
          ) : null}
          <Label text="Operator Notes" styles={styles} />
          <TextInput
            style={[styles.input, styles.notes]}
            value={draft.operator_notes}
            multiline
            textAlignVertical="top"
            onChangeText={operator_notes => setDraft(current => ({...current, operator_notes}))}
            placeholder="Villager approached me at CP Bravo at approximately 1000."
            placeholderTextColor={dark ? '#87919b' : '#68737d'}
          />
          <Label text="Source Statement" styles={styles} />
          <TextInput
            style={[styles.input, styles.notes]}
            value={draft.source_statement}
            multiline
            textAlignVertical="top"
            onChangeText={source_statement => setDraft(current => ({...current, source_statement}))}
            placeholder="Type or record what the source said, then review and correct the text."
            placeholderTextColor={dark ? '#87919b' : '#68737d'}
          />
          <View style={styles.recordingActions}>
            <TouchableOpacity
              style={styles.secondaryButton}
              onPress={startSourceRecording}
              disabled={loading || recordingState !== 'idle'}>
              <Text style={styles.secondaryText}>
                {recordingState === 'recording'
                  ? 'Recording...'
                  : recordingState === 'processing'
                    ? 'Processing...'
                    : 'Start Recording'}
              </Text>
            </TouchableOpacity>
            <TouchableOpacity
              style={[styles.secondaryButton, recordingState !== 'recording' && styles.disabledButton]}
              onPress={stopSourceRecording}
              disabled={recordingState !== 'recording'}>
              <Text style={styles.secondaryText}>
                {recordingState === 'processing' ? 'Finalizing...' : 'Stop Recording'}
              </Text>
            </TouchableOpacity>
          </View>
          {draft.source_audio.length > 0 ? (
            <Text style={styles.audioStatus}>
              {draft.source_audio.length} source audio segment(s) retained locally:{'\n'}
              {draft.source_audio.join('\n')}
            </Text>
          ) : null}
          <TouchableOpacity
            style={styles.collapseHeader}
            onPress={() => setTacticalOpen(current => !current)}
            activeOpacity={0.86}>
            <Text style={styles.collapseTitle}>Tactical Detail (SALUTE)</Text>
            <Text style={styles.collapseStatus}>{tacticalOpen ? 'Hide' : 'Show optional'}</Text>
          </TouchableOpacity>
          {tacticalOpen ? (
            <View style={styles.tacticalBox}>
              {SALUTE_FIELDS.map(field => (
                <View key={field.key}>
                  <Label text={field.label} styles={styles} />
                  <TextInput
                    style={styles.input}
                    value={draft.salute[field.key]}
                    onChangeText={value => updateSalute(field.key, value)}
                    placeholder={field.placeholder}
                    placeholderTextColor={dark ? '#87919b' : '#68737d'}
                  />
                </View>
              ))}
            </View>
          ) : null}
          <Label text="Photo Attachment" styles={styles} />
          <TextInput
            style={styles.input}
            value={photoCaption}
            onChangeText={caption => setPhotoCaption(caption.slice(0, 160))}
            maxLength={160}
            placeholder="Caption for next photo"
            placeholderTextColor={dark ? '#87919b' : '#68737d'}
          />
          <TouchableOpacity style={styles.secondaryButton} onPress={takePhoto} disabled={loading}>
            <Text style={styles.secondaryText}>{loading ? 'Camera...' : 'Take Photo'}</Text>
          </TouchableOpacity>
          {draft.photos.map((photo, index) => (
            <View style={styles.photoRow} key={`${photo.filename}-${index}`}>
              <View style={styles.photoInfo}>
                <Text style={styles.photoText}>{photo.filename}</Text>
                {photo.caption ? <Text style={styles.photoCaption}>{photo.caption}</Text> : null}
              </View>
              <TouchableOpacity
                onPress={() =>
                  setDraft(current => ({
                    ...current,
                    photos: current.photos.filter((_, itemIndex) => itemIndex !== index),
                  }))
                }>
                <Text style={styles.removeText}>Remove</Text>
              </TouchableOpacity>
            </View>
          ))}
          <Label text="GPS Coordinates" styles={styles} />
          <View style={styles.coordinateBox}>
            <Text style={styles.coordinateText}>
              {draft.latitude != null && draft.longitude != null
                ? `${draft.latitude.toFixed(5)}, ${draft.longitude.toFixed(5)}`
                : 'No coordinates captured'}
            </Text>
            <TouchableOpacity style={styles.secondaryButton} onPress={captureLocation} disabled={loading}>
              <Text style={styles.secondaryText}>Capture GPS</Text>
            </TouchableOpacity>
          </View>
          <BigButton label={loading ? 'Saving...' : 'Save Report'} onPress={saveReport} disabled={loading || recordingState !== 'idle'} styles={styles} />
        </ScrollView>
      ) : null}

      {screen === 'save_confirm' && lastSavedReportId && lastExportResult ? (
        <View style={styles.confirmScreen}>
          <Text style={styles.confirmTitle}>Report saved</Text>
          <Text style={styles.confirmBody}>
            Saved as {lastSavedReportId} - exported to Downloads/NergalithFieldNode.
          </Text>
          <Text style={styles.confirmPath}>{lastExportResult.path}</Text>
          <View style={styles.confirmActions}>
            <BigButton label="New Report" onPress={openNewReport} styles={styles} />
            <TouchableOpacity style={styles.secondaryButton} onPress={() => setScreen('saved')} activeOpacity={0.86}>
              <Text style={styles.secondaryText}>View Saved Reports</Text>
            </TouchableOpacity>
            <TouchableOpacity style={styles.secondaryButton} onPress={goHome} activeOpacity={0.86}>
              <Text style={styles.secondaryText}>Home</Text>
            </TouchableOpacity>
          </View>
        </View>
      ) : null}

      {screen === 'saved' ? (
        <ReportList
          title="Saved Reports"
          reports={reports}
          showCount
          emptyText="No saved reports yet."
          highlightId={lastSavedReportId}
          savedMessage={
            lastSavedReportId
              ? `${lastSavedReportId} saved successfully and exported to Downloads/NergalithFieldNode.`
              : undefined
          }
          styles={styles}
          actions={(report: FieldReport) => (
            <View style={styles.rowActions}>
              <TouchableOpacity style={styles.smallButton} onPress={() => openEditReport(report)}>
                <Text style={styles.smallButtonText}>{isLegacySaluteReport(report) ? 'View only' : 'Edit'}</Text>
              </TouchableOpacity>
              <TouchableOpacity style={styles.dangerButton} onPress={() => deleteReport(report.report_id)}>
                <Text style={styles.dangerText}>Delete</Text>
              </TouchableOpacity>
            </View>
          )}
        />
      ) : null}

      {screen === 'export' ? (
        <ReportList
          title="Export Reports"
          reports={reports}
          emptyText="No reports available to export."
          styles={styles}
          actions={(report: FieldReport) => (
            <TouchableOpacity style={styles.smallButton} onPress={() => exportReport(report.report_id)}>
              <Text style={styles.smallButtonText}>Export ZIP</Text>
            </TouchableOpacity>
          )}
        />
      ) : null}

      {screen === 'reference' ? <ReferenceScreen dark={dark} /> : null}

      {screen === 'settings' ? (
        <View style={styles.settings}>
          <Text style={styles.sectionTitle}>Settings</Text>
          <Text style={styles.settingLine}>Dark mode is the default for field use at night.</Text>
          <View style={styles.themeToggleRow}>
            <TouchableOpacity
              style={[styles.themeToggleButton, dark && styles.themeToggleSelected]}
              onPress={() => setThemeMode(true)}
              activeOpacity={0.86}>
              <Text style={[styles.themeToggleText, dark && styles.themeToggleTextSelected]}>
                Dark
              </Text>
            </TouchableOpacity>
            <TouchableOpacity
              style={[styles.themeToggleButton, !dark && styles.themeToggleSelected]}
              onPress={() => setThemeMode(false)}
              activeOpacity={0.86}>
              <Text style={[styles.themeToggleText, !dark && styles.themeToggleTextSelected]}>
                Light
              </Text>
            </TouchableOpacity>
          </View>
          <Text style={styles.settingLine}>Data is stored locally in SQLite on this device.</Text>
          <Text style={styles.settingLine}>No account, server, or cloud connection is required.</Text>
          <TouchableOpacity
            style={styles.eraseButton}
            onPress={() => setScreen('erase_confirm_1')}
            activeOpacity={0.86}>
            <Text style={styles.eraseButtonText}>Erase All Data</Text>
          </TouchableOpacity>
        </View>
      ) : null}

      {screen === 'erase_confirm_1' ? (
        <View style={styles.eraseScreen}>
          <Text style={styles.eraseTitle}>Erase all data?</Text>
          <Text style={styles.eraseBody}>
            This will permanently delete all reports, photos, and drafts from this app. This cannot
            be undone.
          </Text>
          <TouchableOpacity
            style={styles.eraseYesButton}
            onPress={() => setScreen('erase_confirm_2')}
            disabled={loading}
            activeOpacity={0.86}>
            <Text style={styles.eraseYesText}>YES, continue</Text>
          </TouchableOpacity>
          <TouchableOpacity
            style={styles.eraseNoButton}
            onPress={() => setScreen('settings')}
            disabled={loading}
            activeOpacity={0.86}>
            <Text style={styles.eraseNoText}>NO, cancel</Text>
          </TouchableOpacity>
        </View>
      ) : null}

      {screen === 'erase_confirm_2' ? (
        <View style={styles.eraseScreen}>
          <Text style={styles.eraseTitle}>Are you sure?</Text>
          <Text style={styles.eraseBody}>
            This is permanent. The app will be like a fresh install, with no PIN, no reports, no
            drafts, and no attached photos.
          </Text>
          <TouchableOpacity
            style={styles.eraseYesButton}
            onPress={eraseAllData}
            disabled={loading}
            activeOpacity={0.86}>
            <Text style={styles.eraseYesText}>{loading ? 'Erasing...' : 'YES, erase all data'}</Text>
          </TouchableOpacity>
          <TouchableOpacity
            style={styles.eraseNoButton}
            onPress={() => setScreen('settings')}
            disabled={loading}
            activeOpacity={0.86}>
            <Text style={styles.eraseNoText}>NO, cancel</Text>
          </TouchableOpacity>
        </View>
      ) : null}
    </SafeAreaView>
  );
}

function ReportList({
  title,
  reports,
  showCount = false,
  emptyText,
  highlightId,
  savedMessage,
  actions,
  styles,
}: {
  title: string;
  reports: FieldReport[];
  showCount?: boolean;
  emptyText: string;
  highlightId?: string | null;
  savedMessage?: string;
  actions: (report: FieldReport) => React.ReactNode;
  styles: ReturnType<typeof makeStyles>;
}) {
  if (reports.length === 0) {
    return (
      <View style={styles.empty}>
        <Text style={styles.sectionTitle}>{title}</Text>
        <Text style={styles.emptyText}>{emptyText}</Text>
      </View>
    );
  }

  return (
    <FlatList
      contentContainerStyle={styles.list}
      data={reports}
      keyExtractor={item => item.report_id}
      ListHeaderComponent={
        <View style={styles.listHeader}>
          <Text style={styles.sectionTitle}>{title}</Text>
          {showCount ? (
            <Text style={styles.countText}>
              {reports.length} {reports.length === 1 ? 'report' : 'reports'} saved
            </Text>
          ) : null}
          {reports[0] ? (
            <Text style={styles.latestText}>
              Newest: {reports[0].report_id} - {formatDate(reports[0].timestamp)}
            </Text>
          ) : null}
          {savedMessage ? (
            <View style={styles.savedBanner}>
              <Text style={styles.savedBannerTitle}>Saved successfully</Text>
              <Text style={styles.savedBannerText}>{savedMessage}</Text>
            </View>
          ) : null}
        </View>
      }
      renderItem={({item}) => (
        <View style={[styles.reportCard, item.report_id === highlightId && styles.reportCardHighlight]}>
          <View style={styles.reportTopLine}>
            <Text style={styles.reportId}>{item.report_id}</Text>
            <Text style={styles.reportType}>{isLegacySaluteReport(item) ? 'Legacy' : item.type}</Text>
          </View>
          {item.report_id === highlightId ? <Text style={styles.savedTag}>Just saved</Text> : null}
          <Text style={styles.reportMeta}>{formatDate(item.timestamp)}</Text>
          <Text style={styles.reportMeta}>Observer: {item.observer || 'Not set'}</Text>
          <Text style={styles.reportMeta}>
            {item.latitude != null && item.longitude != null ? 'GPS captured' : 'No GPS'} - {item.photos.length} photo(s)
          </Text>
          {item.location_description ? (
            <Text style={styles.reportMeta}>Location: {item.location_description}</Text>
          ) : null}
          <Text style={styles.reportNotes} numberOfLines={3}>
            {item.source_statement || item.operator_notes || item.notes || 'No narrative entered'}
          </Text>
          {actions(item)}
        </View>
      )}
    />
  );
}

function BigButton({
  label,
  onPress,
  disabled,
  styles,
}: {
  label: string;
  onPress: () => void;
  disabled?: boolean;
  styles: ReturnType<typeof makeStyles>;
}) {
  return (
    <TouchableOpacity style={styles.bigButton} onPress={onPress} disabled={disabled} activeOpacity={0.85}>
      <Text style={styles.bigButtonText}>{label}</Text>
    </TouchableOpacity>
  );
}

function MenuTile({
  label,
  detail,
  onPress,
  styles,
}: {
  label: string;
  detail: string;
  onPress: () => void;
  styles: ReturnType<typeof makeStyles>;
}) {
  return (
    <TouchableOpacity style={styles.menuTile} onPress={onPress} activeOpacity={0.86}>
      <Text style={styles.menuTileLabel}>{label}</Text>
      <Text style={styles.menuTileDetail}>{detail}</Text>
    </TouchableOpacity>
  );
}

function Label({text, styles}: {text: string; styles: ReturnType<typeof makeStyles>}) {
  return <Text style={styles.label}>{text}</Text>;
}

function Readonly({
  label,
  value,
  styles,
}: {
  label: string;
  value: string;
  styles: ReturnType<typeof makeStyles>;
}) {
  return (
    <View style={styles.readonly}>
      <Text style={styles.readonlyLabel}>{label}</Text>
      <Text style={styles.readonlyValue}>{value}</Text>
    </View>
  );
}

function makeStyles(dark: boolean) {
  const colors = {
    background: dark ? '#090a0d' : '#f2f3f5',
    surface: dark ? '#14161b' : '#ffffff',
    surfaceAlt: dark ? '#24272f' : '#e3e5e8',
    text: dark ? '#f4f5f7' : '#15171c',
    muted: dark ? '#a3a8b0' : '#606672',
    border: dark ? '#30333b' : '#c9cdd3',
    accent: dark ? '#ff453f' : '#b91c1c',
    accentText: '#ffffff',
    danger: dark ? '#ff6b66' : '#b42318',
  };

  return StyleSheet.create({
    safe: {flex: 1, backgroundColor: colors.background},
    header: {
      minHeight: 92,
      paddingHorizontal: 18,
      paddingVertical: 14,
      borderBottomWidth: 1,
      borderBottomColor: colors.border,
      flexDirection: 'row',
      alignItems: 'center',
      gap: 12,
    },
    logoMark: {
      width: 52,
      height: 52,
      borderRadius: 8,
      backgroundColor: dark ? '#0f1014' : '#1b1d23',
      alignItems: 'center',
      justifyContent: 'center',
      overflow: 'hidden',
    },
    logoImage: {width: 48, height: 48},
    backButton: {
      minHeight: 48,
      paddingHorizontal: 14,
      justifyContent: 'center',
      borderRadius: 6,
      backgroundColor: colors.surfaceAlt,
    },
    backText: {color: colors.text, fontSize: 16, fontWeight: '700'},
    titleBlock: {flex: 1},
    appTitle: {color: colors.text, fontSize: 24, fontWeight: '800'},
    subtitle: {color: colors.muted, fontSize: 15, marginTop: 2},
    pinScreen: {flex: 1, padding: 24, justifyContent: 'center', gap: 14},
    pinLogo: {width: 118, height: 118, alignSelf: 'center', marginBottom: 8},
    pinInput: {
      minHeight: 58,
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.border,
      backgroundColor: colors.surface,
      color: colors.text,
      fontSize: 22,
      fontWeight: '800',
      paddingHorizontal: 16,
      textAlign: 'center',
    },
    pinError: {color: colors.danger, fontSize: 15, fontWeight: '800', textAlign: 'center'},
    home: {flex: 1, padding: 18, justifyContent: 'center', gap: 14},
    versionText: {color: colors.muted, fontSize: 16, fontWeight: '800'},
    tileGrid: {gap: 12},
    menuTile: {
      minHeight: 78,
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.border,
      backgroundColor: colors.surface,
      justifyContent: 'center',
      paddingHorizontal: 18,
      borderLeftWidth: 5,
      borderLeftColor: colors.accent,
    },
    menuTileLabel: {color: colors.text, fontSize: 24, fontWeight: '900'},
    menuTileDetail: {color: colors.muted, fontSize: 15, fontWeight: '700', marginTop: 4},
    bigButton: {
      minHeight: 72,
      borderRadius: 8,
      backgroundColor: colors.accent,
      justifyContent: 'center',
      paddingHorizontal: 18,
    },
    bigButtonText: {color: colors.accentText, fontSize: 24, fontWeight: '800', textAlign: 'center'},
    form: {padding: 18, paddingBottom: 34},
    sectionTitle: {color: colors.text, fontSize: 24, fontWeight: '800', marginBottom: 16},
    readonly: {
      borderWidth: 1,
      borderColor: colors.border,
      backgroundColor: colors.surface,
      padding: 14,
      borderRadius: 8,
      marginBottom: 12,
    },
    readonlyLabel: {color: colors.muted, fontSize: 14, fontWeight: '700', marginBottom: 4},
    readonlyValue: {color: colors.text, fontSize: 18, fontWeight: '700'},
    label: {color: colors.text, fontSize: 17, fontWeight: '800', marginTop: 14, marginBottom: 8},
    input: {
      minHeight: 56,
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.border,
      backgroundColor: colors.surface,
      color: colors.text,
      fontSize: 18,
      paddingHorizontal: 14,
      paddingVertical: 10,
    },
    notes: {minHeight: 130},
    typeGrid: {gap: 10},
    typeButton: {
      minHeight: 54,
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.border,
      backgroundColor: colors.surface,
      justifyContent: 'center',
      paddingHorizontal: 14,
    },
    typeSelected: {backgroundColor: colors.accent, borderColor: colors.accent},
    typeText: {fontSize: 18, color: colors.text, fontWeight: '700'},
    typeTextSelected: {color: colors.accentText},
    reliabilityGrid: {flexDirection: 'row', gap: 8},
    reliabilityButton: {
      flex: 1,
      minHeight: 54,
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.border,
      justifyContent: 'center',
      alignItems: 'center',
    },
    reliabilitySelected: {borderWidth: 3, borderColor: colors.text},
    reliabilityCode: {color: '#ffffff', fontSize: 18, fontWeight: '900'},
    reliabilityHelp: {color: colors.muted, fontSize: 15, fontWeight: '700', marginTop: 8, lineHeight: 21},
    coordinateBox: {
      borderWidth: 1,
      borderColor: colors.border,
      backgroundColor: colors.surface,
      borderRadius: 8,
      padding: 12,
      gap: 10,
    },
    coordinateText: {color: colors.text, fontSize: 18, fontWeight: '700'},
    secondaryButton: {
      minHeight: 56,
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.accent,
      justifyContent: 'center',
      paddingHorizontal: 14,
      marginTop: 4,
    },
    secondaryText: {color: colors.accent, fontSize: 18, fontWeight: '800', textAlign: 'center'},
    collapseHeader: {
      minHeight: 58,
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.border,
      backgroundColor: colors.surface,
      marginTop: 18,
      paddingHorizontal: 14,
      flexDirection: 'row',
      alignItems: 'center',
      gap: 12,
    },
    collapseTitle: {flex: 1, color: colors.text, fontSize: 18, fontWeight: '900'},
    collapseStatus: {color: colors.accent, fontSize: 15, fontWeight: '800'},
    tacticalBox: {
      borderLeftWidth: 4,
      borderLeftColor: colors.accent,
      paddingLeft: 12,
      marginTop: 4,
    },
    recordingActions: {gap: 8},
    disabledButton: {opacity: 0.45},
    audioStatus: {color: colors.muted, fontSize: 13, marginTop: 6},
    photoRow: {
      minHeight: 56,
      marginTop: 8,
      borderBottomWidth: 1,
      borderBottomColor: colors.border,
      flexDirection: 'row',
      alignItems: 'center',
      gap: 12,
    },
    photoInfo: {flex: 1, gap: 3},
    photoText: {color: colors.text, fontSize: 15, fontWeight: '800'},
    photoCaption: {color: colors.muted, fontSize: 14, lineHeight: 19},
    removeText: {color: colors.danger, fontSize: 15, fontWeight: '800'},
    list: {padding: 16, gap: 12},
    listHeader: {gap: 2, marginBottom: 4},
    countText: {color: colors.muted, fontSize: 17, fontWeight: '700'},
    latestText: {color: colors.muted, fontSize: 15, fontWeight: '700', marginBottom: 8},
    savedBanner: {
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.accent,
      backgroundColor: dark ? '#251416' : '#fff1f1',
      padding: 12,
      marginTop: 6,
      marginBottom: 4,
    },
    savedBannerTitle: {color: colors.accent, fontSize: 16, fontWeight: '900'},
    savedBannerText: {color: colors.text, fontSize: 15, lineHeight: 21, marginTop: 4},
    reportCard: {
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.border,
      backgroundColor: colors.surface,
      padding: 14,
    },
    reportCardHighlight: {borderColor: colors.accent, borderWidth: 2},
    reportTopLine: {flexDirection: 'row', alignItems: 'center', gap: 10},
    reportId: {color: colors.text, fontSize: 21, fontWeight: '900'},
    reportType: {
      color: colors.accent,
      fontSize: 16,
      fontWeight: '900',
      paddingHorizontal: 10,
      paddingVertical: 4,
      borderRadius: 6,
      backgroundColor: colors.surfaceAlt,
      overflow: 'hidden',
    },
    savedTag: {color: colors.accent, fontSize: 14, fontWeight: '900', marginTop: 8},
    reportMeta: {color: colors.muted, fontSize: 15, marginTop: 5},
    reportNotes: {color: colors.text, fontSize: 16, marginTop: 10, lineHeight: 22},
    rowActions: {flexDirection: 'row', gap: 10, marginTop: 12},
    smallButton: {
      minHeight: 48,
      borderRadius: 8,
      backgroundColor: colors.accent,
      justifyContent: 'center',
      paddingHorizontal: 16,
      marginTop: 12,
    },
    smallButtonText: {color: colors.accentText, fontSize: 16, fontWeight: '800', textAlign: 'center'},
    dangerButton: {
      minHeight: 48,
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.danger,
      justifyContent: 'center',
      paddingHorizontal: 16,
      marginTop: 12,
    },
    dangerText: {color: colors.danger, fontSize: 16, fontWeight: '800'},
    empty: {flex: 1, alignItems: 'center', justifyContent: 'center', padding: 24},
    emptyText: {color: colors.muted, fontSize: 18, textAlign: 'center'},
    confirmScreen: {flex: 1, padding: 18, justifyContent: 'center', gap: 12},
    confirmTitle: {color: colors.text, fontSize: 30, fontWeight: '900', textAlign: 'center'},
    confirmBody: {color: colors.text, fontSize: 21, fontWeight: '800', textAlign: 'center', lineHeight: 30},
    confirmPath: {color: colors.muted, fontSize: 15, fontWeight: '700', textAlign: 'center', lineHeight: 21},
    confirmActions: {gap: 10, marginTop: 10},
    settings: {padding: 18},
    settingLine: {color: colors.text, fontSize: 18, lineHeight: 27, marginBottom: 12},
    themeToggleRow: {flexDirection: 'row', gap: 10, marginBottom: 16},
    themeToggleButton: {
      flex: 1,
      minHeight: 56,
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.border,
      backgroundColor: colors.surface,
      justifyContent: 'center',
      paddingHorizontal: 14,
    },
    themeToggleSelected: {borderColor: colors.accent, backgroundColor: colors.accent},
    themeToggleText: {color: colors.text, fontSize: 18, fontWeight: '800', textAlign: 'center'},
    themeToggleTextSelected: {color: colors.accentText},
    eraseButton: {
      minHeight: 68,
      borderRadius: 8,
      borderWidth: 2,
      borderColor: colors.danger,
      justifyContent: 'center',
      paddingHorizontal: 18,
      marginTop: 20,
    },
    eraseButtonText: {color: colors.danger, fontSize: 22, fontWeight: '900', textAlign: 'center'},
    eraseScreen: {flex: 1, padding: 22, justifyContent: 'center', gap: 16},
    eraseTitle: {color: colors.danger, fontSize: 31, fontWeight: '900', textAlign: 'center'},
    eraseBody: {
      color: colors.text,
      fontSize: 21,
      lineHeight: 31,
      fontWeight: '800',
      textAlign: 'center',
      marginBottom: 8,
    },
    eraseYesButton: {
      minHeight: 76,
      borderRadius: 8,
      backgroundColor: colors.danger,
      justifyContent: 'center',
      paddingHorizontal: 18,
    },
    eraseYesText: {color: colors.accentText, fontSize: 22, fontWeight: '900', textAlign: 'center'},
    eraseNoButton: {
      minHeight: 76,
      borderRadius: 8,
      borderWidth: 1,
      borderColor: colors.border,
      backgroundColor: colors.surface,
      justifyContent: 'center',
      paddingHorizontal: 18,
    },
    eraseNoText: {color: colors.text, fontSize: 22, fontWeight: '900', textAlign: 'center'},
  });
}

export default App;
