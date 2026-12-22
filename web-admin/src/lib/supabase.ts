export interface BackendConfig {
  url: string;
  anonKey: string;
}

export interface EventDto {
  id: string;
  name: string;
  join_token: string;
  start_at: string | null;
  end_at: string | null;
  retention_days: number;
  download_policy: 'originals' | 'thumbnails' | 'none';
  ai_opt_in: boolean;
  status: 'active' | 'closed';
  created_at: string | null;
  host_name: string | null;
  host_id: string | null;
}

export interface MemberDto {
  id: string;
  event_id: string;
  display_name: string;
  role: 'host' | 'co-host' | 'guest' | 'viewer';
  device_id: string;
  status: 'active' | 'removed';
  pending_count: number;
  last_seen_at: string | null;
  joined_at: string | null;
}

export interface MomentDto {
  id: string;
  event_id: string;
  name: string;
  starts_at: string | null;
  ends_at: string | null;
  sort_order: number;
}

export interface PhotoDto {
  id: string;
  event_id: string;
  member_id: string;
  storage_path: string;
  thumb_path: string;
  bytes: number;
  width: number;
  height: number;
  sha256: string;
  phash: string | null;
  captured_at: string | null;
  uploaded_at: string | null;
  status: 'confirmed' | 'hidden' | 'removed';
  moment_id: string | null;
  tags: string[];
}

export interface AuditDto {
  id: number;
  event_id: string;
  actor_id: string | null;
  action: string;
  target_id: string | null;
  at: string | null;
}

export interface CreateEventInput {
  name: string;
  hostName: string;
  startAtIso: string;
  endAtIso: string | null;
  retentionDays: 30 | 90 | 365;
  downloadPolicy: 'originals' | 'thumbnails' | 'none';
  aiOptIn: boolean;
  moments: string[];
}

export interface CreateEventResult {
  event: EventDto;
  join_token: string;
  member: MemberDto;
  moments: MomentDto[];
}

const BUCKET = 'event-photos';

/**
 * Mirrors SupabaseBackend.kt normalizeSupabaseUrl:
 * Strips trailing slashes and accidental /rest/v1, /storage/v1, /realtime/v1 suffixes.
 * Rejects dashboard URLs (supabase.com, app.supabase.com).
 */
export function normalizeSupabaseUrl(raw: string): string | null {
  let url = raw.trim();
  if (!url) return null;
  if (url.toLowerCase().startsWith('http://')) {
    url = 'https://' + url.slice('http://'.length);
  }
  if (!url.toLowerCase().startsWith('https://')) return null;
  url = url.replace(/\/+$/, '');
  for (const suffix of ['/rest/v1', '/storage/v1', '/realtime/v1']) {
    if (url.toLowerCase().endsWith(suffix)) {
      url = url.slice(0, -suffix.length).replace(/\/+$/, '');
      break;
    }
  }
  try {
    const parsed = new URL(url);
    const host = parsed.hostname.toLowerCase();
    if (host === 'supabase.com' || host === 'www.supabase.com' || host === 'app.supabase.com') {
      return null;
    }
    if ((parsed.pathname && parsed.pathname !== '/') || parsed.search || parsed.hash) {
      return null;
    }
    return `${parsed.protocol}//${parsed.host}`;
  } catch {
    return null;
  }
}

/**
 * Mirrors Time.kt buildInviteUri:
 * Encodes gatherlens://join?invite=<token>&url=<supabaseUrl>&anon=<supabaseAnonKey>
 * so guests scanning the QR code in GatherLens Android never type URL or API key.
 */
export function buildInviteUri(token: string, supabaseUrl: string, supabaseAnonKey: string): string {
  const cleanUrl = supabaseUrl.trim().replace(/\/+$/, '');
  const cleanKey = supabaseAnonKey.trim();
  const params = new URLSearchParams({
    invite: token.trim(),
    url: cleanUrl,
    anon: cleanKey,
  });
  return `gatherlens://join?${params.toString()}`;
}

export class SupabaseAdminClient {
  readonly baseUrl: string;
  readonly apiKey: string;

  constructor(config: BackendConfig) {
    this.baseUrl = config.url.trim().replace(/\/+$/, '');
    this.apiKey = config.anonKey.trim();
  }

  private headers(extra?: Record<string, string>): Record<string, string> {
    return {
      apikey: this.apiKey,
      Authorization: `Bearer ${this.apiKey}`,
      Accept: 'application/json',
      ...extra,
    };
  }

  private async request<T>(path: string, init?: RequestInit): Promise<T> {
    const res = await fetch(`${this.baseUrl}${path}`, {
      ...init,
      headers: {
        ...this.headers(),
        ...(init?.headers as Record<string, string> | undefined),
      },
    });
    const text = await res.text();
    if (!res.ok) {
      let msg = text.slice(0, 240) || `HTTP ${res.status}`;
      try {
        const parsed = JSON.parse(text);
        msg = parsed.message || parsed.error_description || parsed.error || parsed.hint || msg;
      } catch {
        // Keep raw slice
      }
      throw new Error(msg);
    }
    if (!text.trim()) return null as T;
    return JSON.parse(text) as T;
  }

  private rpc<T>(name: string, params: Record<string, unknown>): Promise<T> {
    return this.request<T>(`/rest/v1/rpc/${name}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(params),
    });
  }

  async testConnection(): Promise<void> {
    const data = await this.request<unknown>('/rest/v1/events?select=id&limit=1');
    if (!Array.isArray(data)) {
      throw new Error(
        'That URL answered, but not like a Supabase Data API. Use the Project URL from Project Settings → Data API (https://<project-ref>.supabase.co).'
      );
    }
  }

  listEvents(): Promise<EventDto[]> {
    return this.request<EventDto[]>('/rest/v1/events?select=*&order=created_at.desc');
  }

  fetchMembers(eventId: string): Promise<MemberDto[]> {
    return this.request<MemberDto[]>(
      `/rest/v1/members?select=*&event_id=eq.${encodeURIComponent(eventId)}&order=joined_at.asc`
    );
  }

  fetchMoments(eventId: string): Promise<MomentDto[]> {
    return this.request<MomentDto[]>(
      `/rest/v1/moments?select=*&event_id=eq.${encodeURIComponent(eventId)}&order=sort_order.asc,name.asc`
    );
  }

  fetchPhotos(eventId: string, limit = 300): Promise<PhotoDto[]> {
    return this.request<PhotoDto[]>(
      `/rest/v1/photos?select=*&event_id=eq.${encodeURIComponent(eventId)}&order=captured_at.desc&limit=${limit}`
    );
  }

  fetchAudit(eventId: string, limit = 50): Promise<AuditDto[]> {
    return this.request<AuditDto[]>(
      `/rest/v1/audit_log?select=*&event_id=eq.${encodeURIComponent(eventId)}&order=at.desc&limit=${limit}`
    );
  }

  createEvent(input: CreateEventInput): Promise<CreateEventResult> {
    return this.rpc<CreateEventResult>('create_event', {
      p_name: input.name.trim(),
      p_host_name: input.hostName.trim() || 'Admin',
      p_device_id: 'web-admin',
      p_start_at: input.startAtIso,
      p_end_at: input.endAtIso,
      p_retention_days: input.retentionDays,
      p_download_policy: input.downloadPolicy,
      p_ai_opt_in: input.aiOptIn,
      p_moments: input.moments.map((m) => m.trim()).filter(Boolean),
    });
  }

  moderatePhoto(actorId: string, photoId: string, action: 'hide' | 'remove' | 'restore'): Promise<PhotoDto> {
    return this.rpc<PhotoDto>('moderate_photo', {
      p_actor_id: actorId,
      p_photo_id: photoId,
      p_action: action,
    });
  }

  updateEventPolicy(
    actorId: string,
    eventId: string,
    retentionDays: 30 | 90 | 365,
    downloadPolicy: 'originals' | 'thumbnails' | 'none',
    aiOptIn: boolean
  ): Promise<EventDto> {
    return this.rpc<EventDto>('update_event_policy', {
      p_actor_id: actorId,
      p_event_id: eventId,
      p_retention_days: retentionDays,
      p_download_policy: downloadPolicy,
      p_ai_opt_in: aiOptIn,
    });
  }

  async createSignedDownloadUrl(objectPath: string, expiresInSeconds = 3600): Promise<string> {
    const encodedPath = objectPath
      .split('/')
      .map((seg) => encodeURIComponent(seg))
      .join('/');
    const res = await this.request<{ signedURL?: string; signedUrl?: string }>(
      `/storage/v1/object/sign/${BUCKET}/${encodedPath}`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ expiresIn: expiresInSeconds }),
      }
    );
    const raw = res.signedURL ?? res.signedUrl;
    if (!raw) throw new Error('Storage did not return a signed URL');
    if (raw.startsWith('http://') || raw.startsWith('https://')) return raw;
    if (raw.startsWith('/storage/v1/')) return `${this.baseUrl}${raw}`;
    if (raw.startsWith('/')) return `${this.baseUrl}/storage/v1${raw}`;
    return `${this.baseUrl}/storage/v1/${raw}`;
  }
}
