import {NativeModules, PermissionsAndroid, Platform} from 'react-native';

export type ReportType = 'Person' | 'Vehicle' | 'Activity' | 'Infrastructure' | 'Other';

export type FieldReport = {
  report_id: string;
  observer: string;
  timestamp: string;
  latitude: number | null;
  longitude: number | null;
  type: ReportType;
  source_reliability: string;
  notes: string;
  photos: string[];
};

export type ExportResult = {
  filename: string;
  path: string;
  uri: string;
  reportId: string;
  photoCount: number;
};

export type DraftKind = 'LFI' | 'SALUTE';

export const FieldNode = NativeModules.FieldNodeNative as {
  initialize(): Promise<boolean>;
  getThemeMode(): Promise<'dark' | 'light'>;
  setThemeMode(mode: 'dark' | 'light'): Promise<boolean>;
  isPinConfigured(): Promise<boolean>;
  setPin(pin: string): Promise<boolean>;
  verifyPin(pin: string): Promise<boolean>;
  getNextReportId(): Promise<string>;
  getNextSaluteReportId(): Promise<string>;
  listReports(): Promise<FieldReport[]>;
  saveReport(report: FieldReport): Promise<FieldReport>;
  deleteReport(reportId: string): Promise<boolean>;
  saveDraft(kind: DraftKind, draftJson: string): Promise<boolean>;
  loadDraft(kind: DraftKind): Promise<string | null>;
  clearDraft(kind: DraftKind): Promise<boolean>;
  eraseAllData(): Promise<boolean>;
  captureLocation(): Promise<{latitude: number; longitude: number}>;
  takePhoto(options: {latitude: number | null; longitude: number | null}): Promise<string>;
  startVoiceInput(): Promise<string>;
  exportReport(reportId: string): Promise<ExportResult>;
  shareExport(uri: string, filename: string): Promise<boolean>;
  openExportsFolder(): Promise<boolean>;
};

export function isSaluteReport(report: FieldReport): boolean {
  return report.report_id.startsWith('SL-') || report.notes.startsWith('=== SALUTE REPORT ===');
}

export function isFirReport(report: FieldReport): boolean {
  return !isSaluteReport(report);
}

export async function requestLocationPermission(): Promise<boolean> {
  if (Platform.OS !== 'android') {
    return true;
  }
  const result = await PermissionsAndroid.request(
    PermissionsAndroid.PERMISSIONS.ACCESS_FINE_LOCATION,
  );
  return result === PermissionsAndroid.RESULTS.GRANTED;
}

export async function requestCameraPermission(): Promise<boolean> {
  if (Platform.OS !== 'android') {
    return true;
  }
  const result = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.CAMERA);
  return result === PermissionsAndroid.RESULTS.GRANTED;
}

export async function requestMicrophonePermission(): Promise<boolean> {
  if (Platform.OS !== 'android') {
    return true;
  }
  const result = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.RECORD_AUDIO);
  return result === PermissionsAndroid.RESULTS.GRANTED;
}

export function messageFrom(error: unknown): string {
  if (error instanceof Error) {
    return error.message;
  }
  return String(error);
}

export function formatDate(value: string): string {
  try {
    return new Date(value).toLocaleString();
  } catch {
    return value;
  }
}
