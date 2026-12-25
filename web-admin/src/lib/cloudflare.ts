/** Host/admin accounts manage events. Guest/customer accounts join and view galleries. */
export type AccountType = 'host' | 'guest';

export interface BackendConfig {
  url: string;
  /** Signed-in Cloudflare auth user id, when the sign-in response supplied it. */
  userId?: string;
  /** Account role saved at registration. Older saved configs were host-only. */
  accountType?: AccountType;
  /** Display name from registration/sign-in, used when joining an event. */
  name?: string;
}

interface AuthUserDto {
  id?: string;
  name?: string;
  email?: string;
}

export interface JoinEventResult {
  event: EventDto;
  member: MemberDto;
  moments?: MomentDto[];
  host_name?: string | null;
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
  try {
    const url = new URL(raw.trim());
    if (url.protocol !== 'https:' || url.username || url.password || url.pathname !== '/' || url.search || url.hash ||
        /\.(amplifyapp\.com|supabase\.co)$/i.test(url.hostname)) return null;
    return url.origin;
  } catch { return null; }
}

export function resolveCloudflareBackendUrl(configured: string, origin: string): string | null {
  const url = normalizeBackendUrl(configured);
  // The Worker only accepts same-origin requests; never route credentials to an arbitrary host.
  return url === origin ? url : null;
}

/** Invitation QR codes contain only the event token, never a server address or credentials. */
export function buildInviteUri(token: string): string {
  return `gatherlens://join?${new URLSearchParams({ invite: token.trim() }).toString()}`;
}

/** True only when the backend predates the account-role migration. */
export function isMissingProfilesSchemaError(error: unknown): boolean {
  const message = (error instanceof Error ? error.message : String(error ?? '')).toLowerCase();
  return (
    message.includes('profiles') &&
    (message.includes('does not exist') ||
      message.includes('could not find') ||
      message.includes('schema cache') ||
      message.includes('undefined table'))
  );
}

/** UI-only fallback for identifying the signed-in member when the auth body omits user.id. */
function jwtSubject(token: string): string | null {
  try {
    const payload = token.split('.')[1];
    if (!payload) return null;
    const base64 = payload.replace(/-/g, '+').replace(/_/g, '/');
    const decoded = JSON.parse(atob(base64.padEnd(Math.ceil(base64.length / 4) * 4, '='))) as { sub?: unknown };
    return typeof decoded.sub === 'string' && decoded.sub ? decoded.sub : null;
  } catch {
    return null;
  }
}

export function inviteCodeFromInput(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return '';
  try {
    const url = new URL(trimmed);
    const invite = url.searchParams.get('invite') ?? url.searchParams.get('token');
    if (invite) return invite.trim();
  } catch {
    // Not a URL, treat as a plain code.
  }
  return trimmed;
}

export class CloudflareAdminClient {
  readonly baseUrl: string;
  userId: string | null;
  accountType: AccountType;
  displayName: string;

  constructor(config: BackendConfig) {
    const origin = resolveCloudflareBackendUrl(config.url, window.location.origin);
    if (!origin || origin !== __CLOUDFLARE_BACKEND_URL__) throw new Error('Cloudflare backend URL must match this website.');
    this.baseUrl = origin;
    this.userId = config.userId ?? null;
    this.accountType = config.accountType === 'guest' ? 'guest' : 'host';
    this.displayName = config.name ?? '';
  }

  private token: string | null = null;
  private refreshing: Promise<void> | null = null;

  private async call(path: string, init: RequestInit = {}): Promise<Response> {
    return fetch(`${this.baseUrl}${path}`, {
      ...init,
      credentials: 'same-origin',
      redirect: 'error',
      headers: { 'Content-Type': 'application/json', ...(init.headers as Record<string, string>) },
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

  private applyUser(user?: AuthUserDto): void {
    if (user?.id) this.userId = user.id;
    if (user?.name) this.displayName = user.name;
  }

  async signIn(email: string, password: string): Promise<void> {
    const signedIn = await this.parse<{ user?: AuthUserDto } | null>(
      await this.call('/auth/sign-in/email', {
        method: 'POST',
        credentials: 'same-origin',
        body: JSON.stringify({ email, password }),
      })
    );
    this.applyUser(signedIn?.user);
    try {
      await this.refreshToken();
      this.accountType = await this.resolveAccountType();
    } catch (err) {
      await this.signOut();
      throw err;
    }
  }

  /**
   * Self-service registration from the website. The Worker creates the user and
   * session cookie, then register_account stores the chosen host/guest role.
   */
  async signUp(email: string, password: string, name: string, accountType: AccountType): Promise<void> {
    const signedUp = await this.parse<{ user?: AuthUserDto } | null>(
      await this.call('/auth/sign-up/email', {
        method: 'POST',
        credentials: 'same-origin',
        body: JSON.stringify({ email, password, name }),
      })
    );
    this.applyUser(signedUp?.user);
    if (!this.displayName) this.displayName = name;
    try {
      await this.refreshToken();
      await this.rpc<{ account_type?: string }>('register_account', { p_account_type: accountType });
    } catch (err) {
      const detail = err instanceof Error ? err.message : 'Unknown error';
      await this.signOut();
      throw new Error(
        `Your sign-in was created, but the ${accountType === 'host' ? 'host' : 'guest'} role could not be saved (${detail}). ` +
          'Apply the latest GatherLens database migration, then sign in again.'
      );
    }
    this.accountType = accountType;
  }

  /**
   * Reads this account's role. No row means a legacy account (host-capable), or
   * an older backend without the profiles migration. Network/server errors are
   * surfaced instead of silently turning a guest into a host console.
   */
  private async resolveAccountType(): Promise<AccountType> {
    let rows: { account_type?: string }[] | null;
    try {
      rows = await this.request<{ account_type?: string }[]>('/rest/profiles?select=account_type&limit=1');
    } catch (err) {
      if (isMissingProfilesSchemaError(err)) return 'host';
      throw err;
    }
    const row = rows?.[0];
    if (!row) return 'host';
    // Unknown/malformed values on an existing profile are never treated as host.
    return row.account_type === 'host' ? 'host' : 'guest';
  }

  async restoreSession(): Promise<void> {
    await this.refreshToken();
    this.accountType = await this.resolveAccountType();
  }

  async signOut(): Promise<void> {
    try {
      await this.call('/auth/sign-out', { method: 'POST', credentials: 'same-origin', body: '{}' });
    } catch {
      // Local sign-out below still clears the saved config even if the network is down.
    }
    this.token = null;
    this.userId = null;
  }

  private async refreshToken(): Promise<void> {
    if (!this.refreshing) this.refreshing = (async () => {
      const data = await this.parse<{ token: string }>(await this.call('/auth/token', { credentials: 'same-origin' }));
      if (!data?.token || !jwtSubject(data.token)) throw new Error('The Worker did not return a valid session token.');
      this.token = data.token;
      this.userId = jwtSubject(data.token);
    })().finally(() => { this.refreshing = null; });
    await this.refreshing;
  }

  private async request<T>(path: string, init: RequestInit = {}): Promise<T> {
    if (!this.token) await this.refreshToken();
    const rejected = this.token;
    const run = () => this.call(path, { ...init, headers: { Authorization: `Bearer ${this.token}` } });
    let res = await run();
    if (res.status === 401) {
      if (this.token === rejected) await this.refreshToken();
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

  fetchPhotos(eventId: string, limit = 25, offset = 0, status = 'all'): Promise<PhotoDto[]> {
    return this.request<PhotoDto[]>(
      `/rest/photos?select=*&event_id=eq.${encodeURIComponent(eventId)}&order=captured_at.desc,id.desc&limit=${limit}&offset=${offset}${status === 'all' ? '' : '&status=eq.' + encodeURIComponent(status)}`
    );
  }

  fetchGalleryCounts(eventId: string): Promise<Record<string, number>> {
    return this.request(`/rest/gallery_counts?event_id=${encodeURIComponent(eventId)}`);
  }

  fetchAudit(eventId: string, limit = 50): Promise<AuditDto[]> {
    return this.request<AuditDto[]>(
      `/rest/audit_log?select=*&event_id=eq.${encodeURIComponent(eventId)}&order=at.desc&limit=${limit}`
    );
  }

  /** Guest/customer joins an event using the invite code shared by the host. */
  async joinEvent(joinToken: string, displayName: string): Promise<JoinEventResult> {
    const result = await this.rpc<JoinEventResult>('join_event', {
      p_token: joinToken.trim(),
      p_display_name: displayName.trim() || 'Guest',
      p_device_id: 'web-guest',
    });
    return { ...result, event: withHostId(result.event) };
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

  async fetchThumbnailBatch(paths: string[]): Promise<Record<string, string>> {
    if (!paths.length) return {};
    const rows = await this.request<Record<string, string>>('/rest/thumbnails', {
      method: 'POST', body: JSON.stringify({ paths }),
    });
    return Object.fromEntries(Object.entries(rows).map(([path, data]) => [path, imageDataUrl(data)]));
  }

  async createSignedDownloadUrl(objectPath: string, _expiresInSeconds = 3600): Promise<string> {
    const rows = await this.request<{ data: string }[]>(
      `/rest/photo_files?select=data&path=eq.${encodeURIComponent(objectPath)}`
    );
    if (!rows.length) throw new Error('Photo not found');
    return imageDataUrl(rows[0].data);
  }
}

function imageDataUrl(data: string): string {
  return `data:image/${data.startsWith('UklGR') ? 'webp' : 'jpeg'};base64,${data}`;
}
