export interface BackendConfig {
  url: string;
  anonKey: string;
  /** Signed-in Amplify auth user id, when the sign-in response supplied it. */
  userId?: string;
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
  require_member_approval?: boolean;
  require_upload_approval?: boolean;
  created_at: string | null;
  host_name: string | null;
  host_id: string | null;
  host_user_id?: string | null;
}

function withHostId(event: EventDto): EventDto {
  return { ...event, host_id: event.host_id ?? event.host_user_id ?? null };
}

export interface MemberDto {
  id: string;
  event_id: string;
  user_id?: string;
  display_name: string;
  role: 'host' | 'co-host' | 'guest' | 'viewer';
  device_id: string;
  status: 'active' | 'pending' | 'removed';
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
  status: 'pending' | 'confirmed' | 'hidden' | 'removed';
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

export type PhotoModerationAction = 'approve' | 'reject' | 'hide' | 'remove' | 'restore';
export type MemberReviewAction = 'approve' | 'reject' | 'remove';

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

export function normalizeBackendUrl(raw: string): string | null {
  const url = raw.trim().replace(/\/+$/, '').replace(/\/(rest|auth)$/, '');
  return url.startsWith('https://') ? url : null;
}

/**
 * Mirrors Time.kt buildInviteUri:
 * Encodes gatherlens://join?invite=<token>&url=<backendUrl>&anon=<backendKey>
 * so guests scanning the QR code in GatherLens Android never type URL or API key.
 */
export function buildInviteUri(token: string, backendUrl: string, backendKey: string): string {
  const cleanUrl = backendUrl.trim().replace(/\/+$/, '');
  const cleanKey = backendKey.trim();
  const params = new URLSearchParams({
    invite: token.trim(),
    url: cleanUrl,
    anon: cleanKey,
  });
  return `gatherlens://join?${params.toString()}`;
}

export class AmplifyAdminClient {
  readonly baseUrl: string;
  readonly apiKey: string;
  userId: string | null;

  constructor(config: BackendConfig) {
    this.baseUrl = config.url.trim().replace(/\/+$/, '');
    this.apiKey = config.anonKey.trim();
    this.userId = config.userId ?? null;
  }

  private token: string | null = null;

  private async call(path: string, init: RequestInit = {}): Promise<Response> {
    return fetch(`${this.baseUrl}${path}`, {
      ...init,
      headers: { apikey: this.apiKey, 'Content-Type': 'application/json', ...(init.headers as Record<string, string>) },
    });
  }

  private async parse<T>(res: Response): Promise<T> {
    const text = await res.text();
    if (!res.ok) {
      let msg = text.slice(0, 240) || `HTTP ${res.status}`;
      try {
        const parsed = JSON.parse(text);
        msg = parsed.message || parsed.error || parsed.hint || msg;
      } catch {
        // Keep raw text.
      }
      throw new Error(msg);
    }
    return (text.trim() ? JSON.parse(text) : null) as T;
  }

  async signIn(email: string, password: string): Promise<void> {
    const signedIn = await this.parse<{ user?: { id?: string } } | null>(
      await this.call('/auth/sign-in/email', {
        method: 'POST',
        credentials: 'include',
        body: JSON.stringify({ email, password }),
      })
    );
    if (signedIn?.user?.id) this.userId = signedIn.user.id;
    await this.refreshToken();
  }

  async signOut(): Promise<void> {
    try {
      await this.call('/auth/sign-out', { method: 'POST', credentials: 'include', body: '{}' });
    } catch {
      // Local sign-out below still clears the saved config even if the network is down.
    }
    this.token = null;
    this.userId = null;
  }

  private async refreshToken(): Promise<void> {
    const data = await this.parse<{ token: string }>(await this.call('/auth/token', { credentials: 'include' }));
    this.token = data.token;
  }

  private async request<T>(path: string, init: RequestInit = {}): Promise<T> {
    if (!this.token) await this.refreshToken();
    const run = () => this.call(path, { ...init, headers: { Authorization: `Bearer ${this.token}` } });
    let res = await run();
    if (res.status === 401) {
      await this.refreshToken();
      res = await run();
    }
    return this.parse<T>(res);
  }

  private rpc<T>(name: string, params: Record<string, unknown>): Promise<T> {
    return this.request<T>(`/rest/rpc/${name}`, { method: 'POST', body: JSON.stringify(params) });
  }

  async listEvents(): Promise<EventDto[]> {
    const rows = await this.request<EventDto[]>('/rest/events?select=*&order=created_at.desc');
    return rows.map(withHostId);
  }

  fetchMembers(eventId: string): Promise<MemberDto[]> {
    return this.request<MemberDto[]>(
      `/rest/members?select=*&event_id=eq.${encodeURIComponent(eventId)}&order=joined_at.asc`
    );
  }

  fetchMoments(eventId: string): Promise<MomentDto[]> {
    return this.request<MomentDto[]>(
      `/rest/moments?select=*&event_id=eq.${encodeURIComponent(eventId)}&order=sort_order.asc,name.asc`
    );
  }

  fetchPhotos(eventId: string, limit = 300): Promise<PhotoDto[]> {
    return this.request<PhotoDto[]>(
      `/rest/photos?select=*&event_id=eq.${encodeURIComponent(eventId)}&order=captured_at.desc&limit=${limit}`
    );
  }

  fetchAudit(eventId: string, limit = 50): Promise<AuditDto[]> {
    return this.request<AuditDto[]>(
      `/rest/audit_log?select=*&event_id=eq.${encodeURIComponent(eventId)}&order=at.desc&limit=${limit}`
    );
  }

  async createEvent(input: CreateEventInput): Promise<CreateEventResult> {
    const result = await this.rpc<CreateEventResult>('create_event', {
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
    return { ...result, event: withHostId(result.event) };
  }

  moderatePhoto(
    _actorId: string,
    photoId: string,
    action: PhotoModerationAction
  ): Promise<PhotoDto> {
    return this.rpc<PhotoDto>('moderate_photo', {
      p_photo_id: photoId,
      p_action: action,
    });
  }

  /** Host/co-host approves, rejects or removes a guest member. */
  setMemberStatus(memberId: string, action: MemberReviewAction): Promise<MemberDto> {
    return this.rpc<MemberDto>('set_member_status', {
      p_member_id: memberId,
      p_action: action,
    });
  }

  /** Host turns member-approval and upload-approval gates on or off. */
  async setApprovalRules(eventId: string, requireMemberApproval: boolean, requireUploadApproval: boolean): Promise<EventDto> {
    const event = await this.rpc<EventDto>('set_approval_rules', {
      p_event_id: eventId,
      p_members: requireMemberApproval,
      p_uploads: requireUploadApproval,
    });
    return withHostId(event);
  }

  /** Host permanently deletes the cloud event, its rows and its stored files. */
  async deleteEvent(eventId: string): Promise<void> {
    await this.rpc<unknown>('delete_event', { p_event_id: eventId });
  }

  async updateEventPolicy(
    _actorId: string,
    eventId: string,
    retentionDays: 30 | 90 | 365,
    downloadPolicy: 'originals' | 'thumbnails' | 'none',
    aiOptIn: boolean
  ): Promise<EventDto> {
    const event = await this.rpc<EventDto>('update_event_policy', {
      p_event_id: eventId,
      p_retention_days: retentionDays,
      p_download_policy: downloadPolicy,
      p_ai_opt_in: aiOptIn,
    });
    return withHostId(event);
  }

  async createSignedDownloadUrl(objectPath: string, _expiresInSeconds = 3600): Promise<string> {
    const rows = await this.request<{ data: string }[]>(
      `/rest/photo_files?select=data&path=eq.${encodeURIComponent(objectPath)}`
    );
    if (!rows.length) throw new Error('Photo not found');
    return `data:image/jpeg;base64,${rows[0].data}`;
  }
}
