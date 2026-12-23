import { FormEvent, useCallback, useEffect, useMemo, useState } from 'react';
import {
  Camera,
  Database,
  Grid,
  History,
  LogOut,
  Plus,
  RefreshCw,
  ShieldCheck,
  Sliders,
  Users,
} from 'lucide-react';
import { AnimatePresence, motion } from 'framer-motion';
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
import { ThemeProvider, useTheme } from './theme/ThemeContext';
import { AmbientBackground } from './components/AmbientBackground';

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

function AppContent() {
  const { theme } = useTheme();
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
      <div className={`min-h-screen relative flex items-center justify-center p-6 ${theme.bg}`}>
        <AmbientBackground />
        <form
          className="relative z-10 glass-strong w-full max-w-md p-8 rounded-3xl space-y-6 shadow-2xl"
          onSubmit={handleConnect}
        >
          <div className="flex items-center gap-3">
            <div className={`w-12 h-12 rounded-xl bg-gradient-to-br ${theme.accent} p-[1px] shadow-lg`}>
              <div className="w-full h-full bg-[#090b12] rounded-[11px] flex items-center justify-center">
                <Database className="w-6 h-6 text-white" />
              </div>
            </div>
            <div>
              <h1 className="text-2xl font-bold text-white tracking-tight">GatherLens Admin</h1>
              <span className="badge badge-amber mt-0.5">Admin Only</span>
            </div>
          </div>
          <p className="text-sm text-zinc-400 leading-relaxed">
            Enter your Supabase Project URL and public anon/publishable key once. Guests only scan the event QR code — they never enter any URL or API key.
          </p>
          <div className="space-y-4">
            <div className="space-y-1.5">
              <label htmlFor="sb-url" className="text-xs font-medium text-zinc-400 ml-1">
                Supabase Project URL
              </label>
              <input
                id="sb-url"
                className="input mono"
                placeholder="https://your-project-ref.supabase.co"
                value={urlInput}
                onChange={(e) => setUrlInput(e.target.value)}
                autoFocus
              />
            </div>
            <div className="space-y-1.5">
              <label htmlFor="sb-key" className="text-xs font-medium text-zinc-400 ml-1">
                Anon / Publishable Key
              </label>
              <input
                id="sb-key"
                type="password"
                className="input mono"
                placeholder="eyJhbGciOiJIUzI1NiIs..."
                value={keyInput}
                onChange={(e) => setKeyInput(e.target.value)}
              />
            </div>
            <div className="p-3 rounded-xl bg-white/[0.03] border border-white/[0.08] text-xs text-zinc-400 leading-relaxed">
              <strong className="text-zinc-200">Security note:</strong> Use only the public{' '}
              <span className="mono">anon</span> key, never the <span className="mono">service_role</span> key.
            </div>
          </div>
          {connectError && (
            <div className="p-3 rounded-xl bg-rose-500/10 border border-rose-500/20 text-rose-400 text-xs">
              {connectError}
            </div>
          )}
          <button
            type="submit"
            disabled={connecting}
            className={`w-full py-3 rounded-xl font-semibold text-white bg-gradient-to-r ${theme.accent} hover:brightness-110 transition-all shadow-lg disabled:opacity-60`}
          >
            {connecting ? 'Testing Connection…' : 'Connect Admin Console'}
          </button>
        </form>
      </div>
    );
  }

  const confirmedCount = photos.filter((p) => p.status === 'confirmed').length;
  const hiddenCount = photos.filter((p) => p.status === 'hidden').length;

  return (
    <div className={`min-h-screen flex flex-col relative overflow-x-hidden ${theme.bg}`}>
      <AmbientBackground />

      <header className="sticky top-0 z-40 px-4 sm:px-6 pt-3">
        <div className="max-w-7xl mx-auto glass rounded-2xl px-4 py-2.5 flex items-center justify-between gap-3 shadow-2xl">
          <div className="flex items-center gap-3 min-w-0">
            <div className={`w-9 h-9 rounded-xl bg-gradient-to-br ${theme.accent} p-[1px] shadow-lg shrink-0`}>
              <div className="w-full h-full bg-[#090b12] rounded-[11px] flex items-center justify-center">
                <Camera className="w-4 h-4 text-white" />
              </div>
            </div>
            <div className="flex items-center gap-2.5 min-w-0">
              <span className="font-semibold tracking-tight text-base sm:text-lg text-white truncate">
                GatherLens
              </span>
              <span className={`hidden sm:inline-flex items-center gap-1.5 text-[11px] font-medium px-2.5 py-0.5 rounded-full border ${theme.badge}`}>
                <span className={`w-1.5 h-1.5 rounded-full animate-pulse ${theme.dot}`} />
                Admin
              </span>
            </div>
          </div>

          <nav className="flex items-center bg-white/[0.04] p-1 rounded-xl border border-white/[0.06]">
            <button
              type="button"
              onClick={() => setTab('gallery')}
              className={`px-3.5 py-1.5 rounded-lg text-xs sm:text-sm font-medium transition-all flex items-center gap-1.5 ${
                tab === 'gallery'
                  ? 'bg-white/[0.12] text-white shadow-sm'
                  : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <Grid className="w-3.5 h-3.5" />
              Gallery
            </button>
            <button
              type="button"
              onClick={() => setTab('members')}
              className={`px-3.5 py-1.5 rounded-lg text-xs sm:text-sm font-medium transition-all flex items-center gap-1.5 ${
                tab === 'members'
                  ? 'bg-white/[0.12] text-white shadow-sm'
                  : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <Users className="w-3.5 h-3.5" />
              Members
            </button>
            <button
              type="button"
              onClick={() => setTab('audit')}
              className={`px-3.5 py-1.5 rounded-lg text-xs sm:text-sm font-medium transition-all flex items-center gap-1.5 ${
                tab === 'audit'
                  ? 'bg-white/[0.12] text-white shadow-sm'
                  : 'text-zinc-400 hover:text-zinc-200'
              }`}
            >
              <History className="w-3.5 h-3.5" />
              Audit
            </button>
          </nav>

          <div className="flex items-center gap-1.5">
            <span className="hidden lg:inline-flex badge mono max-w-[200px] truncate" title={config.url}>
              {config.url.replace(/^https?:\/\//, '')}
            </span>
            <button
              type="button"
              onClick={() => {
                void loadEvents();
                if (selectedEventId) void loadEventDetail(selectedEventId);
              }}
              disabled={loadingEvents || loadingDetail}
              className="px-3 py-2 rounded-xl text-xs sm:text-sm font-medium text-zinc-200 hover:bg-white/10 transition-all flex items-center gap-1.5 disabled:opacity-50"
              title="Refresh"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${loadingEvents || loadingDetail ? 'animate-spin' : ''}`} />
              <span className="hidden md:inline">Refresh</span>
            </button>
            <button
              type="button"
              onClick={handleDisconnect}
              className="px-3 py-2 rounded-xl text-xs sm:text-sm font-medium text-white hover:bg-white/10 transition-all flex items-center gap-1.5"
            >
              <LogOut className="w-3.5 h-3.5" />
              <span className="hidden sm:inline">Disconnect</span>
            </button>
          </div>
        </div>
      </header>

      <main className="relative z-10 max-w-7xl mx-auto px-4 sm:px-6 pt-5 pb-20 w-full flex-1 grid grid-cols-1 lg:grid-cols-[260px_1fr] gap-6 items-start">
        <aside className="flex flex-col gap-3">
          <div className="flex items-center justify-between px-1">
            <h2 className="text-xs font-semibold text-zinc-400 uppercase tracking-wider">
              Events ({events.length})
            </h2>
            <button
              type="button"
              onClick={() => setShowCreateModal(true)}
              className={`px-3 py-1.5 rounded-lg text-xs font-medium text-white bg-gradient-to-r ${theme.accent} hover:brightness-110 transition-all shadow-lg flex items-center gap-1`}
            >
              <Plus className="w-3.5 h-3.5" />
              New
            </button>
          </div>

          {eventsError && (
            <div className="p-3 rounded-xl bg-rose-500/10 border border-rose-500/20 text-rose-400 text-xs">
              {eventsError}
            </div>
          )}

          <div className="flex flex-col gap-2">
            {loadingEvents && events.length === 0 && (
              <div className="glass rounded-2xl p-4 text-xs text-zinc-400">Loading events…</div>
            )}
            {events.length === 0 && !loadingEvents && (
              <div className="glass rounded-2xl p-4 text-xs text-zinc-400 leading-relaxed">
                No events yet. Click <strong className="text-white">New</strong> to create one and generate a QR code.
              </div>
            )}
            {events.map((ev) => (
              <button
                key={ev.id}
                type="button"
                onClick={() => setSelectedEventId(ev.id)}
                className={`w-full text-left p-3.5 rounded-2xl border transition-all flex flex-col gap-1 ${
                  ev.id === selectedEventId
                    ? `glass-strong border-white/25 ring-1 ${theme.ring}`
                    : 'glass hover:bg-white/[0.07]'
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-semibold text-sm text-white truncate">{ev.name}</span>
                  <span className={`badge shrink-0 ${ev.status === 'active' ? 'badge-live' : ''}`}>
                    {ev.status}
                  </span>
                </div>
                <span className="text-xs text-zinc-400 truncate">
                  Host: {ev.host_name || 'Admin'} • {ev.retention_days}d
                </span>
              </button>
            ))}
          </div>
        </aside>

        <section className="min-w-0">
          {selectedEvent ? (
            <div className="space-y-6">
              <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                <div>
                  <h1 className="text-3xl font-bold text-white tracking-tight">{selectedEvent.name}</h1>
                  <p className="text-zinc-400 text-sm mt-1">
                    {confirmedCount} live photos • {hiddenCount} hidden • {members.length} members
                  </p>
                </div>
                <span className="badge badge-live self-start sm:self-auto">
                  <ShieldCheck className="w-3.5 h-3.5" />
                  {selectedEvent.status}
                </span>
              </div>

              <QrCard
                eventName={selectedEvent.name}
                joinToken={selectedEvent.join_token}
                supabaseUrl={config.url}
                supabaseAnonKey={config.anonKey}
              />

              <div className="grid grid-cols-1 xl:grid-cols-3 gap-6 items-start">
                <div className="xl:col-span-2 space-y-4">
                  <div className="flex flex-wrap items-center justify-between gap-3">
                    <div className="flex items-center gap-2 text-sm font-medium text-zinc-200">
                      {tab === 'gallery' && (
                        <>
                          <Grid className="w-4 h-4 text-zinc-400" />
                          <span>Gallery ({photos.length})</span>
                        </>
                      )}
                      {tab === 'members' && (
                        <>
                          <Users className="w-4 h-4 text-zinc-400" />
                          <span>Members ({members.length})</span>
                        </>
                      )}
                      {tab === 'audit' && (
                        <>
                          <History className="w-4 h-4 text-zinc-400" />
                          <span>Audit ({audit.length})</span>
                        </>
                      )}
                    </div>

                    {tab === 'gallery' && (
                      <div className="flex flex-wrap gap-1.5">
                        {(['all', 'confirmed', 'hidden', 'removed'] as const).map((f) => (
                          <button
                            key={f}
                            type="button"
                            className={`btn btn-sm capitalize ${photoFilter === f ? 'btn-primary' : ''}`}
                            onClick={() => setPhotoFilter(f)}
                          >
                            {f}
                          </button>
                        ))}
                      </div>
                    )}
                  </div>

                  <div className="glass rounded-3xl p-5 min-h-[360px]">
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
                      <div className="overflow-x-auto">
                        <table className="w-full text-left">
                          <thead>
                            <tr className="text-zinc-400 text-xs uppercase tracking-wider border-b border-white/[0.06]">
                              <th className="pb-3 pl-2">Name</th>
                              <th className="pb-3">Role</th>
                              <th className="pb-3">Status</th>
                              <th className="pb-3 text-right pr-2">Pending</th>
                            </tr>
                          </thead>
                          <tbody className="divide-y divide-white/[0.06]">
                            {members.map((m) => (
                              <tr key={m.id} className="text-sm text-zinc-200">
                                <td className="py-3 pl-2 font-medium">{m.display_name}</td>
                                <td className="py-3">
                                  <span className={`badge ${m.role === 'host' ? 'badge-amber' : ''}`}>
                                    {m.role}
                                  </span>
                                </td>
                                <td className="py-3 text-zinc-400">{m.status}</td>
                                <td className="py-3 text-right pr-2">{m.pending_count}</td>
                              </tr>
                            ))}
                            {members.length === 0 && (
                              <tr>
                                <td colSpan={4} className="py-12 text-center text-zinc-500 text-sm">
                                  No members joined yet. Share the QR code above.
                                </td>
                              </tr>
                            )}
                          </tbody>
                        </table>
                      </div>
                    )}

                    {tab === 'audit' && (
                      <div className="space-y-3">
                        {audit.map((a) => (
                          <div
                            key={a.id}
                            className="flex items-center justify-between py-2.5 border-b border-white/[0.06] last:border-0"
                          >
                            <div className="flex items-center gap-3">
                              <span className="text-xs font-mono text-amber-400 uppercase">{a.action}</span>
                              <span className="text-sm font-mono text-zinc-400">
                                {a.target_id ? `${a.target_id.slice(0, 8)}…` : 'System'}
                              </span>
                            </div>
                            <span className="text-xs text-zinc-500">
                              {a.at ? new Date(a.at).toLocaleString() : ''}
                            </span>
                          </div>
                        ))}
                        {audit.length === 0 && (
                          <div className="py-12 text-center text-zinc-500 text-sm">No audit entries yet.</div>
                        )}
                      </div>
                    )}
                  </div>
                </div>

                <div className="space-y-4">
                  <div className="glass rounded-3xl p-6 space-y-5">
                    <h3 className="text-sm font-semibold text-white flex items-center gap-2">
                      <Sliders className="w-4 h-4 text-zinc-400" />
                      Event Policy
                    </h3>

                    <div className="space-y-4">
                      <div className="space-y-1.5">
                        <label htmlFor="policy-retention" className="text-xs text-zinc-400">
                          Retention Period
                        </label>
                        <select
                          id="policy-retention"
                          className="input"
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
                          <option value={30} className="bg-zinc-900">30 days</option>
                          <option value={90} className="bg-zinc-900">90 days</option>
                          <option value={365} className="bg-zinc-900">365 days</option>
                        </select>
                      </div>

                      <div className="space-y-1.5">
                        <label htmlFor="policy-download" className="text-xs text-zinc-400">
                          Download Permission
                        </label>
                        <select
                          id="policy-download"
                          className="input"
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
                          <option value="originals" className="bg-zinc-900">Originals</option>
                          <option value="thumbnails" className="bg-zinc-900">Thumbnails</option>
                          <option value="none" className="bg-zinc-900">Disabled</option>
                        </select>
                      </div>

                      <label className="flex items-center gap-3 cursor-pointer group pt-1">
                        <div className="relative">
                          <input
                            type="checkbox"
                            className="sr-only peer"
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
                          <div className="w-10 h-5 bg-white/10 rounded-full peer peer-checked:bg-indigo-500 transition-all" />
                          <div className="absolute left-1 top-1 w-3 h-3 bg-white rounded-full peer-checked:translate-x-5 transition-all" />
                        </div>
                        <span className="text-sm text-zinc-300 group-hover:text-white transition-colors">
                          AI Grouping
                        </span>
                      </label>
                    </div>
                  </div>

                  <div className="glass rounded-3xl p-5 flex items-center justify-between">
                    <div className="flex items-center gap-3">
                      <div className="w-10 h-10 rounded-xl bg-amber-500/10 flex items-center justify-center text-amber-400">
                        <ShieldCheck className="w-5 h-5" />
                      </div>
                      <div>
                        <p className="text-xs text-zinc-400 font-medium">Event Status</p>
                        <p className="text-sm font-bold text-white capitalize">{selectedEvent.status}</p>
                      </div>
                    </div>
                    <span className="badge">SECURE</span>
                  </div>
                </div>
              </div>
            </div>
          ) : (
            <div className="glass rounded-3xl flex flex-col items-center justify-center py-20 px-6 text-center">
              <div className="w-20 h-20 rounded-3xl bg-white/5 flex items-center justify-center mb-6">
                <Camera className="w-10 h-10 text-zinc-500" />
              </div>
              <h2 className="text-2xl font-bold text-white mb-2">
                {loadingEvents ? 'Loading events…' : 'No Event Selected'}
              </h2>
              <p className="text-zinc-400 max-w-sm text-sm mb-6">
                {loadingEvents
                  ? 'Fetching your events from Supabase.'
                  : 'Select an existing event from the sidebar or create a new one to manage QR invites and photos.'}
              </p>
              {!loadingEvents && (
                <button
                  type="button"
                  onClick={() => setShowCreateModal(true)}
                  className={`px-4 py-2.5 rounded-xl text-sm font-semibold text-white bg-gradient-to-r ${theme.accent} hover:brightness-110 transition-all shadow-lg flex items-center gap-2`}
                >
                  <Plus className="w-4 h-4" />
                  Create Event
                </button>
              )}
            </div>
          )}
        </section>
      </main>

      {showCreateModal && (
        <CreateEventModal onClose={() => setShowCreateModal(false)} onCreate={handleCreateEvent} />
      )}

      <div className="fixed bottom-6 right-6 z-50 pointer-events-none">
        <AnimatePresence>
          {toast && (
            <motion.div
              key="toast"
              initial={{ opacity: 0, y: 20 }}
              animate={{ opacity: 1, y: 0 }}
              exit={{ opacity: 0, scale: 0.95 }}
              className="glass-strong px-5 py-3 rounded-2xl shadow-2xl border border-white/10 flex items-center gap-3"
            >
              <div className={`w-2 h-2 rounded-full animate-pulse ${theme.dot}`} />
              <span className="text-sm font-medium text-white">{toast}</span>
            </motion.div>
          )}
        </AnimatePresence>
      </div>
    </div>
  );
}

export default function App() {
  return (
    <ThemeProvider>
      <AppContent />
    </ThemeProvider>
  );
}
