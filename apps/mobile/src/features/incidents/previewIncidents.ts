import type { GeoInput, Incident, Parish } from '../../api/incidents';

/** Synthetic data for the offline design preview (token 'preview'): no network call is made. */
export const PREVIEW_PARISHES: Parish[] = [
  { parishRef: 'preview-tabacundo', name: 'Tabacundo' },
  { parishRef: 'preview-malchingui', name: 'Malchinguí' },
  { parishRef: 'preview-tocachi', name: 'Tocachi' },
];

/** The incident a preview report "creates"; it is also the first one in the list. */
export const PREVIEW_INCIDENT_ID = 'preview-incident-1';

const INCIDENTS: Incident[] = [
  {
    incidentId: PREVIEW_INCIDENT_ID, category: 'ROADS', summary: 'Bache en vía principal',
    description: 'Bache profundo junto a la parada de buses, riesgo para motos y bicicletas.',
    status: 'IN_REVIEW', parishRef: 'preview-tabacundo', reasonCode: null,
    createdAt: '2026-12-20T14:30:00Z', updatedAt: '2026-12-22T09:10:00Z',
  },
  {
    incidentId: 'preview-incident-2', category: 'STREET_LIGHTING', summary: 'Luminaria apagada en la plaza',
    description: 'Tres postes sin luz desde hace una semana.',
    status: 'ASSIGNED', parishRef: 'preview-malchingui', reasonCode: null,
    createdAt: '2026-12-15T19:05:00Z', updatedAt: '2026-12-18T11:00:00Z',
  },
  {
    incidentId: 'preview-incident-3', category: 'WATER', summary: 'Fuga de agua potable',
    description: 'Fuga constante en la esquina de la escuela.',
    status: 'RESOLVED', parishRef: 'preview-tocachi', reasonCode: null,
    createdAt: '2026-12-02T08:20:00Z', updatedAt: '2026-12-05T16:45:00Z',
  },
  {
    incidentId: 'preview-incident-4', category: 'DRAINS', summary: 'Alcantarilla tapada',
    description: 'Se inunda la calle cuando llueve.',
    status: 'REJECTED', parishRef: null, reasonCode: 'OUTSIDE_TERRITORY',
    createdAt: '2026-11-28T10:00:00Z', updatedAt: '2026-11-29T10:00:00Z',
  },
];

export const previewIncidents = (): Incident[] => INCIDENTS;

export const previewIncident = (incidentId: string): Incident | null =>
  INCIDENTS.find((incident) => incident.incidentId === incidentId) ?? null;

/** Synthetic point (Tabacundo centre, rounded) used when the preview "gets the current coordinates". */
export const PREVIEW_GEO: GeoInput = { latitude: 0.04, longitude: -78.2, accuracyMeters: 12 };
