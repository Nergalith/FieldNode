import type {FieldReport} from '../../utils/fieldNode';

export type SaluteStepKey = 'size' | 'activity' | 'location' | 'unit' | 'time' | 'equipment' | 'photo' | 'review';

export type SaluteDraft = {
  report_id: string;
  timestamp: string;
  observer: string;
  size: string;
  activity: string;
  location: string;
  unit: string;
  time_observed: string;
  equipment: string;
  latitude: number | null;
  longitude: number | null;
  photos: string[];
};

export function emptySaluteDraft(reportId = ''): SaluteDraft {
  return {
    report_id: reportId,
    timestamp: new Date().toISOString(),
    observer: '',
    size: '',
    activity: '',
    location: '',
    unit: '',
    time_observed: new Date().toLocaleString(),
    equipment: '',
    latitude: null,
    longitude: null,
    photos: [],
  };
}

export function saluteToFieldReport(draft: SaluteDraft): FieldReport {
  const notes = [
    '=== SALUTE REPORT ===',
    `Size: ${draft.size || 'Not given'}`,
    `Activity: ${draft.activity || 'Not given'}`,
    `Location: ${draft.location || 'Not given'}`,
    `Unit: ${draft.unit || 'Not given'}`,
    `Time: ${draft.time_observed || 'Not given'}`,
    `Equipment: ${draft.equipment || 'Not given'}`,
  ].join('\n');

  return {
    report_id: draft.report_id,
    observer: draft.observer.trim() || 'Field Reporter',
    timestamp: draft.timestamp,
    latitude: draft.latitude,
    longitude: draft.longitude,
    type: 'Activity',
    source_reliability: 'F',
    notes,
    photos: draft.photos,
  };
}

export function saluteDraftFromReport(report: FieldReport): SaluteDraft {
  const values = new Map<string, string>();

  for (const line of report.notes.split('\n')) {
    const separator = line.indexOf(':');
    if (separator < 0) {
      continue;
    }
    const key = line.slice(0, separator).trim().toLowerCase();
    const value = line.slice(separator + 1).trim();
    values.set(key, value === 'Not given' ? '' : value);
  }

  return {
    report_id: report.report_id,
    timestamp: report.timestamp || new Date().toISOString(),
    observer: report.observer,
    size: values.get('size') || '',
    activity: values.get('activity') || '',
    location: values.get('location') || '',
    unit: values.get('unit') || '',
    time_observed: values.get('time') || new Date().toLocaleString(),
    equipment: values.get('equipment') || '',
    latitude: report.latitude,
    longitude: report.longitude,
    photos: [...report.photos],
  };
}
