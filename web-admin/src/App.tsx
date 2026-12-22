import { FormEvent, useCallback, useEffect, useMemo, useState } from 'react';
import {
  Camera,
  Database,
  LogOut,
  Plus,
  RefreshCw,
  ShieldCheck,
  Sliders,
  Users,
  History,
} from 'lucide-react';
import {
  AuditDto,
  BackendConfig,
  CreateEventInput,
  EventDto,
  MemberDto,
  normalizeSupabaseUrl,
  PhotoDto,
  SupabaseAdminClient,
} from './lib/supabase';
import { QrCard } from './components/QrCard';
import { CreateEventModal } from './components/CreateEventModal';
import { PhotoGrid } from './components/PhotoGrid';

const STORAGE_KEY = 'gatherlens_admin_backend_v1';

function loadSavedConfig(): BackendConfig | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<BackendConfig>;
    if (parsed.url && parsed.anonKey) {
      return { url: parsed.url, anonKey: parsed.anonKey };
    }
  } catch {
    // ignore corrupt storage
  }
  return null;
}

export default function App() {
  const [config, setConfig] = useState<BackendConfig | null>(() => loadSavedConfig());
  const [urlInput, setUrlInput] = useState(config?.url ?? '');
  const [keyInput, setKeyInput] = useState(config?.anonKey ?? '');
  const [connecting, setConnecting] = useState(false);
  const [connectError, setConnectError] = useState<string | null>(null);

  const client = useMemo(() => (config ? new SupabaseAdminClient(config) : null), [config]);

  const [events, setEvents] = useState<EventDto[]>([]);
  const [selectedEventId, setSelectedEventId] = useState<string | null>(null);
  const [loadingEvents, setLoadingEvents] = useState(false);
  const [eventsError, setEventsError] = useState<string | null>(null);
  const [showCreateModal, setShowCreateModal] = useState(false);

  const [members, setMembers] = useState<MemberDto[]>([]);
  const [photos, setPhotos] = useState<PhotoDto[]>([]);
  const [audit, setAudit] = useState<AuditDto[]>([]);
  const [thumbUrls, setThumbUrls] = useState<Record<string, string>>({});
  const [loadingDetail, setLoadingDetail] = useState(false);
  const [tab, setTab] = useState<'gallery' | 'members' | 'audit'>('gallery');
  const [photoFilter, setPhotoFilter] = useState<'all' | 'confirmed' | 'hidden' | 'removed'>('all');
  const [busyPhotoId, setBusyPhotoId] = useState<string | null>(null);
  const [savingPolicy, setSavingPolicy] = useState(false);
  const [toast, setToast] = useState<string | null>(null);

  const showToast = useCallback((msg: string) => {
    setToast(msg);
    window.setTimeout(() => {
      setToast((prev) => (prev === msg ? null : prev));
    }, 3000);
  }, []);

  const loadEvents = useCallback(async () => {
    if (!client) return;
    setLoadingEvents(true);
    setEventsError(null);
    try {
      const list = await client.listEvents();
      setEvents(list);
      setSelectedEventId((prev) => {
        if (prev && list.some((e) => e.id === prev)) return prev;
        return list[0]?.id ?? null;
      });
    } catch (err) {
      setEventsError(err instanceof Error ? err.message : 'Failed to load events');
    } finally {
      setLoadingEvents(false);
    }
  }, [client]);

  const loadEventDetail = useCallback(
    async (eventId: string) => {
      if (!client) return;
      setLoadingDetail(true);
      try {
        const [mList, pList, aList] = await Promise.all([
          client.fetchMembers(eventId),
          client.fetchPhotos(eventId),
          client.fetchAudit(eventId),
        ]);
        setMembers(mList);
        setPhotos(pList);
        setAudit(aList);

        const entries = await Promise.all(
          pList.slice(0, 60).map(async (p) => {
            try {
              const signed = await client.createSignedDownloadUrl(p.thumb_path || p.storage_path, 3600);
              return [p.id, signed] as const;
            } catch {
              return null;
            }
          })
        );
        const nextThumbs: Record<string, string> = {};
        for (const item of entries) {
          if (item) nextThumbs[item[0]] = item[1];
        }
        setThumbUrls(nextThumbs);
      } catch (err) {
        showToast(err instanceof Error ? err.message : 'Failed to refresh event');
      } finally {
        setLoadingDetail(false);
      }
    },
    [client, showToast]
  );

  useEffect(() => {
    if (client) {
      void loadEvents();
    }
  }, [client, loadEvents]);

  useEffect(() => {
    if (client && selectedEventId) {
      void loadEventDetail(selectedEventId);
    } else {
      setMembers([]);
      setPhotos([]);
      setAudit([]);
      setThumbUrls({});
    }
  }, [client, selectedEventId, loadEventDetail]);

  const selectedEvent = useMemo(
    () => events.find((e) => e.id === selectedEventId) ?? null,
    [events, selectedEventId]
  );

  const membersById = useMemo(() => new Map(members.map((m) => [m.id, m])), [members]);

  const actorId = useMemo(() => {
    if (!selectedEvent) return null;
    if (selectedEvent.host_id) return selectedEvent.host_id;
    return members.find((m) => m.role === 'host' || m.role === 'co-host')?.id ?? null;
  }, [selectedEvent, members]);

  const filteredPhotos = useMemo(() => {
    if (photoFilter === 'all') return photos;
    return photos.filter((p) => p.status === photoFilter);
  }, [photos, photoFilter]);

  const handleConnect = async (e: FormEvent) => {
    e.preventDefault();
    const normalized = normalizeSupabaseUrl(urlInput);
    const anonKey = keyInput.trim();
    if (!normalized) {
      setConnectError('Enter a valid Supabase Project URL (https://<project-ref>.supabase.co).');
      return;
    }
    if (!anonKey) {
      setConnectError('Enter your Supabase anon / publishable key.');
      return;
    }
    setConnecting(true);
    setConnectError(null);
    try {
      const nextClient = new SupabaseAdminClient({ url: normalized, anonKey });
      await nextClient.testConnection();
      const nextConfig = { url: normalized, anonKey };
      localStorage.setItem(STORAGE_KEY, JSON.stringify(nextConfig));
      setConfig(nextConfig);
    } catch (err) {
      setConnectError(err instanceof Error ? err.message : 'Connection failed');
    } finally {
      setConnecting(false);
    }
  };

  const handleDisconnect = () => {
    localStorage.removeItem(STORAGE_KEY);
    setConfig(null);
    setEvents([]);
    setSelectedEventId(null);
  };

  const handleCreateEvent = async (input: CreateEventInput) => {
    if (!client) return;
    const res = await client.createEvent(input);
    setEvents((prev) => [res.event, ...prev]);
    setSelectedEventId(res.event.id);
    showToast(`Created "${res.event.name}" — QR ready for guests`);
  };

  const handleModerate = async (photoId: string, action: 'hide' | 'remove' | 'restore') => {
    if (!client || !actorId) return;
    setBusyPhotoId(photoId);
    try {
      const updated = await client.moderatePhoto(actorId, photoId, action);
      setPhotos((prev) => prev.map((p) => (p.id === updated.id ? updated : p)));
      showToast(`Photo ${action === 'restore' ? 'restored' : action === 'hide' ? 'hidden' : 'removed'}`);
      if (selectedEventId) {
        const aList = await client.fetchAudit(selectedEventId);
        setAudit(aList);
      }
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Moderation failed');
    } finally {
      setBusyPhotoId(null);
    }
  };

  const handleUpdatePolicy = async (
    retentionDays: 30 | 90 | 365,
    downloadPolicy: 'originals' | 'thumbnails' | 'none',
    aiOptIn: boolean
  ) => {
    if (!client || !selectedEvent || !actorId) return;
    setSavingPolicy(true);
    try {
      const updated = await client.updateEventPolicy(actorId, selectedEvent.id, retentionDays, downloadPolicy, aiOptIn);
      setEvents((prev) => prev.map((e) => (e.id === updated.id ? updated : e)));
      showToast('Event policy updated');
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Failed to update policy');
    } finally {
      setSavingPolicy(false);
    }
  };

  if (!config) {
    return (
      <div className="app-shell" style={{ justifyContent: 'center', alignItems: 'center', padding: 24 }}>
        <form className="card" style={{ width: '100%', maxWidth: 480 }} onSubmit={handleConnect}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10, marginBottom: 8 }}>
            <span className="brand-dot" />
            <span style={{ fontWeight: 700, fontSize: 18 }}>GatherLens Admin</span>
            <span className="badge badge-amber">Admin Only</span>
          </div>
          <p style={{ margin: '0 0 20px', fontSize: 13, color: 'var(--text-lo)', lineHeight: 1.5 }}>
            Enter your Supabase Project URL and public anon/publishable key once. Guests only scan the event QR code — they never enter any URL or API key.
          </p>

          <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
            <div className="field">
              <label htmlFor="sb-url">Supabase Project URL</label>
              <input
                id="sb-url"
                className="input mono"
                placeholder="https://your-project-ref.supabase.co"
                value={urlInput}
                onChange={(e) => setUrlInput(e.target.value)}
                autoFocus
              />
            </div>

            <div className="field">
              <label htmlFor="sb-key">Supabase Anon / Publishable Key</label>
              <input
                id="sb-key"
                type="password"
                className="input mono"
                placeholder="eyJhbGciOiJIUzI1NiIs..."
                value={keyInput}
                onChange={(e) => setKeyInput(e.target.value)}
              />
            </div>

            <div
              style={{
                padding: '10px 12px',
                borderRadius: 10,
                background: 'var(--surface-2)',
                border: '1px solid var(--outline)',
                fontSize: 12,
                color: 'var(--text-lo)',
                lineHeight: 1.45,
              }}
            >
              <strong style={{ color: 'var(--text-hi)' }}>Security note:</strong> Use only the public <span className="mono">anon</span> key, never the <span className="mono">service_role</span> key.
            </div>

            {connectError && (
              <div className="badge badge-danger" style={{ padding: '10px 12px', borderRadius: 10, justifyContent: 'flex-start' }}>
                {connectError}
              </div>
            )}

            <button type="submit" className="btn btn-primary" disabled={connecting} style={{ marginTop: 4 }}>
              <Database size={15} />
              {connecting ? 'Testing Connection…' : 'Connect Admin Console'}
            </button>
          </div>
        </form>
      </div>
    );
  }

  const confirmedCount = photos.filter((p) => p.status === 'confirmed').length;
  const hiddenCount = photos.filter((p) => p.status === 'hidden').length;

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <span className="brand-dot" />
          <span>GatherLens</span>
          <span className="badge badge-amber">Admin</span>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
          <span className="badge mono" title={config.url}>
            {config.url.replace(/^https?:\/\//, '')}
          </span>
          <button
            type="button"
            className="btn btn-sm"
            onClick={() => {
              void loadEvents();
              if (selectedEventId) void loadEventDetail(selectedEventId);
            }}
            disabled={loadingEvents || loadingDetail}
          >
            <RefreshCw size={14} />
            Refresh
          </button>
          <button type="button" className="btn btn-sm" onClick={handleDisconnect}>
            <LogOut size={14} />
            Disconnect
          </button>
        </div>
      </header>

      <main className="layout">
        <aside style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
            <h2 style={{ margin: 0, fontSize: 14, color: 'var(--text-lo)', textTransform: 'uppercase', letterSpacing: '0.06em' }}>
              Events ({events.length})
            </h2>
            <button type="button" className="btn btn-primary btn-sm" onClick={() => setShowCreateModal(true)}>
              <Plus size={14} />
              New Event
            </button>
          </div>

          {eventsError && (
            <div className="badge badge-danger" style={{ padding: '10px 12px', borderRadius: 10, justifyContent: 'flex-start' }}>
              {eventsError}
            </div>
          )}

          <div className="event-list">
            {events.length === 0 && !loadingEvents && (
              <div className="card" style={{ fontSize: 13, color: 'var(--text-lo)' }}>
                No events yet. Click <strong>New Event</strong> to create one and generate a QR code.
              </div>
            )}
            {events.map((ev) => (
              <button
                key={ev.id}
                type="button"
                className={`event-item ${ev.id === selectedEventId ? 'active' : ''}`}
                onClick={() => setSelectedEventId(ev.id)}
              >
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
                  <span style={{ fontWeight: 600, fontSize: 14 }}>{ev.name}</span>
                  <span className={`badge ${ev.status === 'active' ? 'badge-live' : ''}`}>{ev.status}</span>
                </div>
                <span style={{ fontSize: 12, color: 'var(--text-lo)' }}>
                  Host: {ev.host_name || 'Admin'} • {ev.retention_days}d
                </span>
              </button>
            ))}
          </div>
        </aside>

        <section style={{ display: 'flex', flexDirection: 'column', gap: 20, minWidth: 0 }}>
          {!selectedEvent ? (
            <div className="card" style={{ padding: 48, textAlign: 'center', color: 'var(--text-lo)' }}>
              {loadingEvents ? 'Loading events…' : 'Select or create an event to manage QR invites and photos.'}
            </div>
          ) : (
            <>
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 16, flexWrap: 'wrap' }}>
                <div>
                  <h1 style={{ margin: 0, fontSize: 26, letterSpacing: '-0.02em' }}>{selectedEvent.name}</h1>
                  <p style={{ margin: '4px 0 0', fontSize: 13, color: 'var(--text-lo)' }}>
                    {confirmedCount} live photos • {hiddenCount} hidden • {members.length} members
                  </p>
                </div>
                <div style={{ display: 'flex', gap: 8 }}>
                  <span className="badge badge-live">
                    <ShieldCheck size={13} />
                    {selectedEvent.status}
                  </span>
                </div>
              </div>

              <QrCard
                eventName={selectedEvent.name}
                joinToken={selectedEvent.join_token}
                supabaseUrl={config.url}
                supabaseAnonKey={config.anonKey}
              />

              <div className="card" style={{ display: 'flex', flexWrap: 'wrap', gap: 16, alignItems: 'center', justifyContent: 'space-between' }}>
                <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <Sliders size={16} color="var(--amber)" />
                  <strong style={{ fontSize: 14 }}>Event Policy</strong>
                </div>

                <div style={{ display: 'flex', flexWrap: 'wrap', gap: 12, alignItems: 'center' }}>
                  <select
                    className="input"
                    style={{ width: 'auto', padding: '7px 10px', fontSize: 13 }}
                    disabled={savingPolicy || !actorId}
                    value={selectedEvent.retention_days}
                    onChange={(e) =>
                      void handleUpdatePolicy(
                        Number(e.target.value) as 30 | 90 | 365,
                        selectedEvent.download_policy,
                        selectedEvent.ai_opt_in
                      )
                    }
                  >
                    <option value={30}>30 days retention</option>
                    <option value={90}>90 days retention</option>
                    <option value={365}>365 days retention</option>
                  </select>

                  <select
                    className="input"
                    style={{ width: 'auto', padding: '7px 10px', fontSize: 13 }}
                    disabled={savingPolicy || !actorId}
                    value={selectedEvent.download_policy}
                    onChange={(e) =>
                      void handleUpdatePolicy(
                        selectedEvent.retention_days as 30 | 90 | 365,
                        e.target.value as 'originals' | 'thumbnails' | 'none',
                        selectedEvent.ai_opt_in
                      )
                    }
                  >
                    <option value="originals">Downloads: Originals</option>
                    <option value="thumbnails">Downloads: Thumbnails</option>
                    <option value="none">Downloads: Disabled</option>
                  </select>

                  <label style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 13, cursor: 'pointer' }}>
                    <input
                      type="checkbox"
                      disabled={savingPolicy || !actorId}
                      checked={selectedEvent.ai_opt_in}
                      onChange={(e) =>
                        void handleUpdatePolicy(
                          selectedEvent.retention_days as 30 | 90 | 365,
                          selectedEvent.download_policy,
                          e.target.checked
                        )
                      }
                    />
                    AI grouping
                  </label>
                </div>
              </div>

              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 12 }}>
                <div style={{ display: 'flex', gap: 8 }}>
                  <button
                    type="button"
                    className={`btn btn-sm ${tab === 'gallery' ? 'btn-primary' : ''}`}
                    onClick={() => setTab('gallery')}
                  >
                    <Camera size={14} />
                    Gallery ({photos.length})
                  </button>
                  <button
                    type="button"
                    className={`btn btn-sm ${tab === 'members' ? 'btn-primary' : ''}`}
                    onClick={() => setTab('members')}
                  >
                    <Users size={14} />
                    Members ({members.length})
                  </button>
                  <button
                    type="button"
                    className={`btn btn-sm ${tab === 'audit' ? 'btn-primary' : ''}`}
                    onClick={() => setTab('audit')}
                  >
                    <History size={14} />
                    Audit ({audit.length})
                  </button>
                </div>

                {tab === 'gallery' && (
                  <div style={{ display: 'flex', gap: 6 }}>
                    {(['all', 'confirmed', 'hidden', 'removed'] as const).map((f) => (
                      <button
                        key={f}
                        type="button"
                        className={`btn btn-sm ${photoFilter === f ? 'btn-primary' : ''}`}
                        onClick={() => setPhotoFilter(f)}
                      >
                        {f}
                      </button>
                    ))}
                  </div>
                )}
              </div>

              {tab === 'gallery' && (
                <PhotoGrid
                  photos={filteredPhotos}
                  membersById={membersById}
                  thumbUrls={thumbUrls}
                  canModerate={Boolean(actorId)}
                  busyPhotoId={busyPhotoId}
                  onModerate={(id, action) => void handleModerate(id, action)}
                />
              )}

              {tab === 'members' && (
                <div className="card" style={{ padding: 0, overflow: 'hidden' }}>
                  <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: 13 }}>
                    <thead>
                      <tr style={{ borderBottom: '1px solid var(--outline)', color: 'var(--text-lo)', textAlign: 'left' }}>
                        <th style={{ padding: '12px 16px' }}>Name</th>
                        <th style={{ padding: '12px 16px' }}>Role</th>
                        <th style={{ padding: '12px 16px' }}>Status</th>
                        <th style={{ padding: '12px 16px' }}>Pending</th>
                      </tr>
                    </thead>
                    <tbody>
                      {members.map((m) => (
                        <tr key={m.id} style={{ borderBottom: '1px solid var(--outline)' }}>
                          <td style={{ padding: '12px 16px', fontWeight: 600 }}>{m.display_name}</td>
                          <td style={{ padding: '12px 16px' }}>
                            <span className={`badge ${m.role === 'host' ? 'badge-amber' : ''}`}>{m.role}</span>
                          </td>
                          <td style={{ padding: '12px 16px' }}>{m.status}</td>
                          <td style={{ padding: '12px 16px', color: 'var(--text-lo)' }}>{m.pending_count}</td>
                        </tr>
                      ))}
                      {members.length === 0 && (
                        <tr>
                          <td colSpan={4} style={{ padding: 24, textAlign: 'center', color: 'var(--text-lo)' }}>
                            No members joined yet. Share the QR code above.
                          </td>
                        </tr>
                      )}
                    </tbody>
                  </table>
                </div>
              )}

              {tab === 'audit' && (
                <div className="card" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                  {audit.length === 0 && (
                    <span style={{ fontSize: 13, color: 'var(--text-lo)' }}>No audit entries yet.</span>
                  )}
                  {audit.map((a) => (
                    <div
                      key={a.id}
                      style={{
                        display: 'flex',
                        justifyContent: 'space-between',
                        alignItems: 'center',
                        fontSize: 13,
                        paddingBottom: 8,
                        borderBottom: '1px solid var(--outline)',
                      }}
                    >
                      <div>
                        <span className="mono" style={{ color: 'var(--amber)' }}>
                          {a.action}
                        </span>
                        {a.target_id && (
                          <span className="mono" style={{ color: 'var(--text-lo)', marginLeft: 8, fontSize: 12 }}>
                            {a.target_id.slice(0, 8)}…
                          </span>
                        )}
                      </div>
                      <span style={{ fontSize: 12, color: 'var(--text-lo)' }}>
                        {a.at ? new Date(a.at).toLocaleString() : ''}
                      </span>
                    </div>
                  ))}
                </div>
              )}
            </>
          )}
        </section>
      </main>

      {showCreateModal && (
        <CreateEventModal onClose={() => setShowCreateModal(false)} onCreate={handleCreateEvent} />
      )}

      {toast && (
        <div
          style={{
            position: 'fixed',
            bottom: 24,
            right: 24,
            zIndex: 70,
            padding: '10px 16px',
            borderRadius: 12,
            background: 'var(--surface-3)',
            border: '1px solid var(--amber)',
            color: 'var(--text-hi)',
            fontSize: 13,
            fontWeight: 600,
            boxShadow: '0 10px 30px rgba(0,0,0,0.45)',
          }}
        >
          {toast}
        </div>
      )}
    </div>
  );
}
