import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Camera,
  Check,
  Clock,
  Grid,
  History,
  LogOut,
  Plus,
  RefreshCw,
  ShieldCheck,
  Sliders,
  Trash2,
  Users,
  X,
} from 'lucide-react';
import { AnimatePresence, motion } from 'framer-motion';
import {
  AccountType,
  AuditDto,
  BackendConfig,
  CreateEventInput,
  EventDto,
  MemberDto,
  MemberReviewAction,
  PhotoDto,
  PhotoModerationAction,
  CloudflareAdminClient,
  resolveCloudflareBackendUrl,
} from './lib/cloudflare';
import { QrCard } from './components/QrCard';
import { CreateEventModal } from './components/CreateEventModal';
import { PhotoGrid } from './components/PhotoGrid';
import { AuthScreen } from './components/AuthScreen';
import { JoinEventPanel } from './components/JoinEventPanel';
import { ThemeProvider, useTheme } from './theme/ThemeContext';
import { AmbientBackground } from './components/AmbientBackground';

const PAGE_SIZE = 24;
const STORAGE_KEY = 'gatherlens_cloudflare_session_v3';
const cloudflareUrl = resolveCloudflareBackendUrl(__CLOUDFLARE_BACKEND_URL__, window.location.origin);

function loadSavedConfig(): BackendConfig | null {
  try {
    localStorage.removeItem('gatherlens_admin_backend_v2');
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<BackendConfig>;
    if (cloudflareUrl && parsed.url === cloudflareUrl) {
      return {
        url: cloudflareUrl,
        ...(parsed.userId ? { userId: parsed.userId } : {}),
        ...(parsed.accountType === 'guest' || parsed.accountType === 'host'
          ? { accountType: parsed.accountType }
          : {}),
        ...(parsed.name ? { name: parsed.name } : {}),
      };
    }
  } catch {
    // ignore corrupt storage
  }
  return null;
}

function AppContent() {
  const { theme } = useTheme();
  const [config, setConfig] = useState<BackendConfig | null>(null);
  const [restoring, setRestoring] = useState(true);
  useEffect(() => {
    let active = true;
    const saved = loadSavedConfig();
    if (!saved) { setRestoring(false); return; }
    const restored = new CloudflareAdminClient(saved);
    restored.restoreSession().then(() => {
      if (!active) return;
      const next = { ...saved, userId: restored.userId ?? undefined, accountType: restored.accountType };
      localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
      setConfig(next);
    }).catch(() => {
      if (active) localStorage.removeItem(STORAGE_KEY);
    }).finally(() => { if (active) setRestoring(false); });
    return () => { active = false; };
  }, []);

  const client = useMemo(() => (config ? new CloudflareAdminClient(config) : null), [config]);
  const accountType: AccountType = config?.accountType === 'guest' ? 'guest' : 'host';
  const isHostAccount = accountType === 'host';

  const [events, setEvents] = useState<EventDto[]>([]);
  const [selectedEventId, setSelectedEventId] = useState<string | null>(null);
  const [loadingEvents, setLoadingEvents] = useState(false);
  const [eventsError, setEventsError] = useState<string | null>(null);
  const [showCreateModal, setShowCreateModal] = useState(false);

  const [members, setMembers] = useState<MemberDto[]>([]);
  const [photos, setPhotos] = useState<PhotoDto[]>([]);
  const [counts, setCounts] = useState<Record<string, number>>({});
  const [audit, setAudit] = useState<AuditDto[]>([]);
  const [thumbUrls, setThumbUrls] = useState<Record<string, string>>({});
  const [loadingDetail, setLoadingDetail] = useState(false);
  const [page, setPage] = useState(0);
  const [hasNext, setHasNext] = useState(false);
  const [search, setSearch] = useState('');
  const [debouncedSearch, setDebouncedSearch] = useState('');
  const [thumbLoading, setThumbLoading] = useState(false);
  const detailVersion = useRef(0);
  useEffect(() => {
    const timer = window.setTimeout(() => setDebouncedSearch(search.trim().toLowerCase()), 250);
    return () => window.clearTimeout(timer);
  }, [search]);
  const [tab, setTab] = useState<'gallery' | 'members' | 'audit'>('gallery');
  const [photoFilter, setPhotoFilter] = useState<'all' | 'pending' | 'confirmed' | 'hidden' | 'removed'>('all');
  const [busyPhotoId, setBusyPhotoId] = useState<string | null>(null);
  const [busyMemberId, setBusyMemberId] = useState<string | null>(null);
  const [savingPolicy, setSavingPolicy] = useState(false);
  const [savingRules, setSavingRules] = useState(false);
  const [deletingEvent, setDeletingEvent] = useState(false);
  const [confirmDeleteOpen, setConfirmDeleteOpen] = useState(false);
  const [toast, setToast] = useState<string | null>(null);
  const thumbsRef = useRef<Record<string, string>>({});
  const mutatingRef = useRef(false);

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
    async (eventId: string, silent = false) => {
      if (!client) return;
      const version = ++detailVersion.current;
      if (!silent) setLoadingDetail(true);
      try {
        const [mList, pList, aList, totals] = await Promise.all([
          client.fetchMembers(eventId),
          client.fetchPhotos(eventId, PAGE_SIZE + 1, page * PAGE_SIZE, photoFilter),
          client.fetchAudit(eventId),
          client.fetchGalleryCounts(eventId),
        ]);
        // Do not overwrite a just-completed moderation action with a stale poll.
        if (version !== detailVersion.current || (silent && mutatingRef.current)) return;
        setCounts(totals);
        setMembers(mList);
        setHasNext(pList.length > PAGE_SIZE);
        const visible = pList.slice(0, PAGE_SIZE);
        setPhotos(visible);
        setAudit(aList);

        const nextThumbs: Record<string, string> = {};
        for (const p of visible) if (thumbsRef.current[p.id]) nextThumbs[p.id] = thumbsRef.current[p.id];
        const missing = visible.filter(p => p.thumb_path && !nextThumbs[p.id]);
        setThumbLoading(missing.length > 0);
        for (let i = 0; i < missing.length; i += 12) {
          const chunk = missing.slice(i, i + 12);
          try {
            const batch = await client.fetchThumbnailBatch(chunk.map(p => p.thumb_path));
            for (const p of chunk) if (batch[p.thumb_path]) nextThumbs[p.id] = batch[p.thumb_path];
          } catch { /* keep gallery metadata usable if storage is pending */ }
          if (version !== detailVersion.current) return;
          thumbsRef.current = { ...nextThumbs };
          setThumbUrls({ ...nextThumbs });
        }
        if (version === detailVersion.current) {
          thumbsRef.current = nextThumbs;
          setThumbUrls(nextThumbs);
          setThumbLoading(false);
        }
      } catch (err) {
        if (!silent) showToast(err instanceof Error ? err.message : 'Failed to refresh event');
      } finally {
        if (version === detailVersion.current) { setLoadingDetail(false); setThumbLoading(false); }
      }
    },
    [client, showToast, page, photoFilter]
  );

  useEffect(() => {
    if (client) {
      void loadEvents();
    }
  }, [client, loadEvents]);

  useEffect(() => {
    if (client && selectedEventId) {
      thumbsRef.current = {};
      setThumbUrls({});
      setPhotos([]);
      setCounts({});
      void loadEventDetail(selectedEventId);
    } else {
      thumbsRef.current = {};
      setMembers([]);
      setPhotos([]);
      setAudit([]);
      setThumbUrls({});
    }
    return () => { detailVersion.current++; };
  }, [client, selectedEventId, loadEventDetail]);

  // Live approval queue: poll lightly and only download thumbnails for new photos.
  useEffect(() => {
    if (!client || !selectedEventId) return;
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible' && !mutatingRef.current && !loadingDetail && !thumbLoading) {
        void loadEventDetail(selectedEventId, true);
      }
    }, 6000);
    return () => window.clearInterval(timer);
  }, [client, selectedEventId, loadEventDetail, loadingDetail, thumbLoading]);

  const selectedEvent = useMemo(
    () => events.find((e) => e.id === selectedEventId) ?? null,
    [events, selectedEventId]
  );

  const membersById = useMemo(() => new Map(members.map((m) => [m.id, m])), [members]);

  const selectedMember = useMemo(() => {
    const uid = client?.userId;
    return uid ? members.find((m) => m.user_id === uid) ?? null : null;
  }, [members, client]);
  const waitingForApproval = selectedMember?.status === 'pending';
  const membershipRemoved = selectedMember?.status === 'removed';

  const actorMember = useMemo(() => {
    const uid = client?.userId;
    if (uid) return members.find((m) => m.user_id === uid) ?? null;
    // Legacy saved host configs may predate the stored user id.
    if (!isHostAccount) return null;
    return members.find((m) => m.role === 'host') ?? members.find((m) => m.role === 'co-host') ?? null;
  }, [members, client, isHostAccount]);
  const actorId = actorMember?.id ?? null;
  // Only the signed-in event creator is trusted with the destructive cloud delete.
  // The server's delete_event RPC enforces the same host_user_id = auth.uid() rule.
  const isHost = Boolean(
    selectedEvent &&
      client?.userId &&
      selectedEvent.host_user_id === client.userId
  );
  // Guest/customer accounts never get management controls; a host account viewing
  // someone else's event as an ordinary guest is read-only there too.
  const canManage = Boolean(isHostAccount && actorMember && (isHost || actorMember.role === 'co-host'));

  // A guest who is still waiting for approval only has the gallery tab available.
  useEffect(() => {
    if (!canManage && tab !== 'gallery') setTab('gallery');
  }, [canManage, tab]);

  const filteredPhotos = useMemo(() => {
    if (photoFilter === 'all') return photos;
    return photos.filter((p) => p.status === photoFilter);
  }, [photos, photoFilter]);

  const handleAuthenticated = (nextConfig: BackendConfig) => {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(nextConfig));
    setConfig(nextConfig);
    setTab('gallery');
    setPhotoFilter('all');
    setSelectedEventId(null);
    setPage(0);
  };

  const handleDisconnect = async () => {
    const previous = client;
    if (previous) await previous.signOut();
    localStorage.removeItem(STORAGE_KEY);
    setConfig(null);
    setEvents([]);
    setSelectedEventId(null);
    setMembers([]);
    setPhotos([]);
    setAudit([]);
    setShowCreateModal(false);
    setConfirmDeleteOpen(false);
  };

  const handleJoinEvent = async (inviteCode: string, displayName: string) => {
    if (!client) throw new Error('Please sign in again.');
    const result = await client.joinEvent(inviteCode, displayName);
    await loadEvents();
    setPage(0);
    setPhotoFilter('all');
    setSelectedEventId(result.event.id);
    setTab('gallery');
    showToast(
      result.member.status === 'pending'
        ? `Request sent to join "${result.event.name}" — waiting for the host's approval`
        : `Joined "${result.event.name}"`
    );
  };

  const handleCreateEvent = async (input: CreateEventInput) => {
    if (!client || !isHostAccount) return;
    mutatingRef.current = true;
    try {
      const res = await client.createEvent(input);
      setEvents((prev) => [res.event, ...prev]);
      setPage(0);
      setPhotoFilter('all');
      setSelectedEventId(res.event.id);
      showToast(`Created "${res.event.name}" — QR ready for guests`);
    } finally {
      mutatingRef.current = false;
    }
  };

  const handleModerate = async (photoId: string, action: PhotoModerationAction) => {
    if (!client || !actorId || mutatingRef.current) return;
    mutatingRef.current = true;
    detailVersion.current++;
    setBusyPhotoId(photoId);
    const previous = photos.find(p => p.id === photoId);
    const status: PhotoDto['status'] = action === 'hide' ? 'hidden' : action === 'remove' || action === 'reject' ? 'removed' : 'confirmed';
    setPhotos(prev => prev.map(p => p.id === photoId ? { ...p, status } : p));
    try {
      const updated = await client.moderatePhoto(actorId, photoId, action);
      setPhotos((prev) => prev.map((p) => (p.id === updated.id ? updated : p)));
      const verb =
        action === 'approve'
          ? 'approved and published'
          : action === 'reject'
          ? 'rejected and removed'
          : action === 'restore'
          ? 'restored'
          : action === 'hide'
          ? 'hidden'
          : 'removed';
      showToast(`Photo ${verb}`);
      if (selectedEventId) {
        void client.fetchAudit(selectedEventId).then(setAudit).catch(() => {});
      }
    } catch (err) {
      if (previous) setPhotos(prev => prev.map(p => p.id === photoId ? previous : p));
      showToast(err instanceof Error ? err.message : 'Moderation failed');
    } finally {
      setBusyPhotoId(null);
      mutatingRef.current = false;
      if (selectedEventId) void loadEventDetail(selectedEventId, true);
    }
  };

  const handleReviewMember = async (memberId: string, action: MemberReviewAction) => {
    if (!client || !actorId) return;
    mutatingRef.current = true;
    setBusyMemberId(memberId);
    try {
      const updated = await client.setMemberStatus(memberId, action);
      setMembers((prev) => prev.map((m) => (m.id === updated.id ? updated : m)));
      const verb = action === 'approve' ? 'approved' : action === 'reject' ? 'rejected' : 'removed';
      showToast(`${updated.display_name} ${verb}`);
      if (selectedEventId) {
        const aList = await client.fetchAudit(selectedEventId);
        setAudit(aList);
      }
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Member review failed');
    } finally {
      setBusyMemberId(null);
      mutatingRef.current = false;
    }
  };

  const handleApprovalRules = async (requireMemberApproval: boolean, requireUploadApproval: boolean) => {
    if (!client || !selectedEvent || !actorId) return;
    mutatingRef.current = true;
    setSavingRules(true);
    try {
      const updated = await client.setApprovalRules(selectedEvent.id, requireMemberApproval, requireUploadApproval);
      setEvents((prev) => prev.map((e) => (e.id === updated.id ? { ...e, ...updated } : e)));
      showToast('Approval rules updated');
      void loadEventDetail(selectedEvent.id);
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Failed to update approval rules');
    } finally {
      setSavingRules(false);
      mutatingRef.current = false;
    }
  };

  const handleDeleteEvent = async () => {
    if (!client || !isHost || !selectedEvent || deletingEvent) return;
    const eventId = selectedEvent.id;
    const eventName = selectedEvent.name;
    mutatingRef.current = true;
    setDeletingEvent(true);
    try {
      await client.deleteEvent(eventId);
      setEvents((prev) => prev.filter((e) => e.id !== eventId));
      setPage(0);
      setPhotoFilter('all');
      setSelectedEventId((prev) => (prev === eventId ? null : prev));
      setMembers([]);
      setPhotos([]);
      setAudit([]);
      thumbsRef.current = {};
      setThumbUrls({});
      setConfirmDeleteOpen(false);
      showToast(`Deleted "${eventName}" from the cloud`);
      await loadEvents();
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Failed to delete event');
    } finally {
      setDeletingEvent(false);
      mutatingRef.current = false;
    }
  };

  const handleUpdatePolicy = async (
    retentionDays: 30 | 90 | 365,
    downloadPolicy: 'originals' | 'thumbnails' | 'none',
    aiOptIn: boolean
  ) => {
    if (!client || !selectedEvent || !actorId) return;
    mutatingRef.current = true;
    setSavingPolicy(true);
    try {
      const updated = await client.updateEventPolicy(actorId, selectedEvent.id, retentionDays, downloadPolicy, aiOptIn);
      setEvents((prev) => prev.map((e) => (e.id === updated.id ? updated : e)));
      showToast('Event policy updated');
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Failed to update policy');
    } finally {
      setSavingPolicy(false);
      mutatingRef.current = false;
    }
  };

  if (restoring) return <div className="min-h-screen flex items-center justify-center text-zinc-300">Restoring session…</div>;
  if (!config) {
    return (
      <AuthScreen defaultUrl={cloudflareUrl || ''} onAuthenticated={handleAuthenticated} />
    );
  }

  const confirmedCount = counts.confirmed ?? 0;
  const hiddenCount = counts.hidden ?? 0;
  const pendingPhotoCount = counts.pending ?? 0;
  const pendingMembers = members.filter((m) => m.status === 'pending');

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
                {isHostAccount ? 'Host' : 'Guest'}
              </span>
            </div>
          </div>

          {canManage && (
          <nav className="flex items-center bg-white/[0.04] p-1 rounded-xl border border-white/[0.06]" aria-label="Event views">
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
          )}

          <div className="flex items-center gap-1.5">
            {isHostAccount && (
              <span className="hidden lg:inline-flex badge mono max-w-[200px] truncate" title={config.url}>
                {config.url.replace(/^https?:\/\//, '')}
              </span>
            )}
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
              <span className="hidden sm:inline">Sign out</span>
            </button>
          </div>
        </div>
      </header>

      <main className="relative z-10 max-w-7xl mx-auto px-4 sm:px-6 pt-5 pb-20 w-full flex-1 grid grid-cols-1 lg:grid-cols-[260px_1fr] gap-6 items-start">
        <aside className="flex flex-col gap-3">
          <JoinEventPanel
            key={config.url}
            defaultName={config.name || client?.displayName || ''}
            onJoin={handleJoinEvent}
          />

          <div className="flex items-center justify-between px-1 pt-1">
            <h2 className="text-xs font-semibold text-zinc-400 uppercase tracking-wider">
              {isHostAccount ? `Events (${events.length})` : `Joined events (${events.length})`}
            </h2>
            {isHostAccount && (
              <button
                type="button"
                onClick={() => setShowCreateModal(true)}
                className={`px-3 py-1.5 rounded-lg text-xs font-medium text-white bg-gradient-to-r ${theme.accent} hover:brightness-110 transition-all shadow-lg flex items-center gap-1`}
              >
                <Plus className="w-3.5 h-3.5" />
                New
              </button>
            )}
          </div>

          {eventsError && (
            <div className="p-3 rounded-xl bg-rose-500/10 border border-rose-500/20 text-rose-400 text-xs">
              {eventsError}
            </div>
          )}

          <input className="input mb-2" aria-label="Search events" placeholder="Search events…" value={search} onChange={e => setSearch(e.target.value)} />
          <div className="flex flex-col gap-2">
            {loadingEvents && events.length === 0 && (
              <div aria-label="Loading events" className="space-y-2">{[1,2,3].map(i => <div key={i} className="skeleton h-16 rounded-2xl" />)}</div>
            )}
            {events.length === 0 && !loadingEvents && (
              <div className="glass rounded-2xl p-4 text-xs text-zinc-400 leading-relaxed">
                {isHostAccount ? (
                  <>
                    No events yet. Click <strong className="text-white">New</strong> to create one and generate a QR code.
                  </>
                ) : (
                  "You haven't joined any events yet. Enter an invite code above to open the shared gallery."
                )}
              </div>
            )}
            {debouncedSearch && !events.some(ev => ev.name.toLowerCase().includes(debouncedSearch)) && <p className="text-xs text-zinc-400 p-3">No matching events.</p>}
            {events.filter(ev => ev.name.toLowerCase().includes(debouncedSearch)).map((ev) => (
              <button
                key={ev.id}
                type="button"
                onClick={() => { setPage(0); setPhotoFilter('all'); setSelectedEventId(ev.id); }}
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
                    {canManage ? (
                      <>
                        {confirmedCount} live photos • {hiddenCount} hidden • {members.length} members
                        {(pendingPhotoCount > 0 || pendingMembers.length > 0) &&
                          ` • ${pendingPhotoCount} upload${pendingPhotoCount === 1 ? '' : 's'} and ${pendingMembers.length} member${pendingMembers.length === 1 ? '' : 's'} awaiting approval`}
                      </>
                    ) : waitingForApproval ? (
                      <>Requested as {selectedMember?.display_name || config.name || 'Guest'} • waiting for host approval</>
                    ) : membershipRemoved ? (
                      <>Your membership in this event is no longer active</>
                    ) : (
                      <>{confirmedCount} live photo{confirmedCount === 1 ? '' : 's'} in this event's shared gallery</>
                    )}
                  </p>
                </div>
                <span className="badge badge-live self-start sm:self-auto">
                  <ShieldCheck className="w-3.5 h-3.5" />
                  {selectedEvent.status}
                </span>
              </div>

              {membershipRemoved && !canManage ? (
                <div className="glass rounded-3xl p-8 sm:p-10 flex flex-col items-center text-center gap-4">
                  <div className="w-16 h-16 rounded-2xl bg-rose-500/15 border border-rose-500/20 text-rose-300 flex items-center justify-center">
                    <X className="w-7 h-7" />
                  </div>
                  <div>
                    <h2 className="text-xl font-bold text-white">Access removed</h2>
                    <p className="text-sm text-zinc-400 mt-2 max-w-md leading-relaxed">
                      The host removed this account from <strong className="text-zinc-200">{selectedEvent.name}</strong>.
                      The gallery is hidden. Ask the host to re-approve you from their members list if this was a mistake.
                    </p>
                  </div>
                  <span className="badge badge-danger">Removed by host</span>
                </div>
              ) : waitingForApproval ? (
                <div className="glass rounded-3xl p-8 sm:p-10 flex flex-col items-center text-center gap-4">
                  <div className="w-16 h-16 rounded-2xl bg-amber-500/15 border border-amber-400/20 text-amber-300 flex items-center justify-center">
                    <Clock className="w-7 h-7" />
                  </div>
                  <div>
                    <h2 className="text-xl font-bold text-white">Waiting for host approval</h2>
                    <p className="text-sm text-zinc-400 mt-2 max-w-md leading-relaxed">
                      Your request to join <strong className="text-zinc-200">{selectedEvent.name}</strong> as{' '}
                      <strong className="text-zinc-200">{selectedMember?.display_name || config.name || 'Guest'}</strong> was
                      sent. This page checks automatically and opens the gallery as soon as the host approves you.
                    </p>
                  </div>
                  <span className="badge badge-amber">Pending approval</span>
                </div>
              ) : (
                <>
              {canManage && (pendingMembers.length > 0 || pendingPhotoCount > 0) && (
                <div className="glass rounded-3xl p-4 border border-amber-400/25 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                  <div className="flex items-start gap-3">
                    <div className="w-9 h-9 rounded-xl bg-amber-500/15 flex items-center justify-center text-amber-300 shrink-0">
                      <ShieldCheck className="w-4.5 h-4.5" />
                    </div>
                    <div>
                      <p className="text-sm font-semibold text-white">Approval queue</p>
                      <p className="text-xs text-zinc-400 mt-0.5">
                        {pendingMembers.length} member{pendingMembers.length === 1 ? '' : 's'} waiting to join by display name •{' '}
                        {pendingPhotoCount} upload{pendingPhotoCount === 1 ? '' : 's'} waiting to be published to the live gallery
                      </p>
                    </div>
                  </div>
                  <div className="flex flex-wrap gap-2 shrink-0">
                    {pendingMembers.length > 0 && (
                      <button
                        type="button"
                        className="btn btn-sm"
                        onClick={() => setTab('members')}
                      >
                        <Users className="w-3.5 h-3.5" />
                        Review members ({pendingMembers.length})
                      </button>
                    )}
                    {pendingPhotoCount > 0 && (
                      <button
                        type="button"
                        className="btn btn-sm btn-primary"
                        onClick={() => {
                          setTab('gallery');
                          setPage(0); setPhotoFilter('pending');
                        }}
                      >
                        <Check className="w-3.5 h-3.5" />
                        Review uploads ({pendingPhotoCount})
                      </button>
                    )}
                  </div>
                </div>
              )}

              {canManage && (
                <QrCard
                  eventName={selectedEvent.name}
                  joinToken={selectedEvent.join_token}
                />
              )}

              <div className={canManage ? 'grid grid-cols-1 xl:grid-cols-3 gap-6 items-start' : 'space-y-4'}>
                <div className={canManage ? 'xl:col-span-2 space-y-4' : 'space-y-4'}>
                  <div className="flex flex-wrap items-center justify-between gap-3">
                    <div className="flex items-center gap-2 text-sm font-medium text-zinc-200">
                      {(!canManage || tab === 'gallery') && (
                        <>
                          <Grid className="w-4 h-4 text-zinc-400" />
                          <span>Gallery ({photos.length})</span>
                        </>
                      )}
                      {canManage && tab === 'members' && (
                        <>
                          <Users className="w-4 h-4 text-zinc-400" />
                          <span>Members ({members.length})</span>
                        </>
                      )}
                      {canManage && tab === 'audit' && (
                        <>
                          <History className="w-4 h-4 text-zinc-400" />
                          <span>Audit ({audit.length})</span>
                        </>
                      )}
                    </div>

                    {canManage && tab === 'gallery' && (
                      <div className="flex flex-wrap gap-1.5">
                        {(['all', 'pending', 'confirmed', 'hidden', 'removed'] as const).map((f) => (
                          <button
                            key={f}
                            type="button"
                            className={`btn btn-sm capitalize ${photoFilter === f ? 'btn-primary' : ''}`}
                            onClick={() => { setPage(0); setPhotoFilter(f); }}
                          >
                            {f}
                          </button>
                        ))}
                      </div>
                    )}
                  </div>

                  <div className="glass rounded-3xl p-5 min-h-[360px]">
                    {(!canManage || tab === 'gallery') && (
                      <div>
                      {loadingDetail ? <div className="photo-grid" aria-label="Loading gallery">{Array.from({length:6},(_,i) => <div key={i} className="skeleton aspect-square rounded-xl" />)}</div> : <PhotoGrid
                        photos={canManage ? filteredPhotos : photos}
                        membersById={membersById}
                        thumbUrls={thumbUrls}
                        thumbLoading={thumbLoading}
                        canModerate={canManage}
                        busyPhotoId={busyPhotoId}
                        onModerate={(id, action) => void handleModerate(id, action)}
                      />}
                      <div className="flex items-center justify-between gap-2 mt-4">
                        <button className="btn btn-sm" disabled={page === 0 || loadingDetail} onClick={() => setPage(p => p - 1)}>Previous</button>
                        <span className="text-xs text-zinc-400">Page {page + 1}</span>
                        <button className="btn btn-sm" disabled={!hasNext || loadingDetail} onClick={() => setPage(p => p + 1)}>Next</button>
                      </div>
                      </div>
                    )}

                    {canManage && tab === 'members' && (
                      <div className="overflow-x-auto">
                        <table className="w-full text-left">
                          <thead>
                            <tr className="text-zinc-400 text-xs uppercase tracking-wider border-b border-white/[0.06]">
                              <th className="pb-3 pl-2">Name</th>
                              <th className="pb-3">Role</th>
                              <th className="pb-3">Status</th>
                              <th className="pb-3 text-center">Pending uploads</th>
                              <th className="pb-3 text-right pr-2">Actions</th>
                            </tr>
                          </thead>
                          <tbody className="divide-y divide-white/[0.06]">
                            {members.map((m) => {
                              const memberBusy = busyMemberId === m.id;
                              const reviewable = canManage && (m.role === 'guest' || m.role === 'viewer');
                              return (
                                <tr key={m.id} className="text-sm text-zinc-200">
                                  <td className="py-3 pl-2 font-medium">{m.display_name}</td>
                                  <td className="py-3">
                                    <span className={`badge ${m.role === 'host' ? 'badge-amber' : ''}`}>
                                      {m.role}
                                    </span>
                                  </td>
                                  <td className="py-3">
                                    <span
                                      className={`badge ${
                                        m.status === 'pending'
                                          ? 'badge-amber'
                                          : m.status === 'removed'
                                          ? 'badge-danger'
                                          : 'badge-live'
                                      }`}
                                    >
                                      {m.status === 'pending' ? 'pending approval' : m.status}
                                    </span>
                                  </td>
                                  <td className="py-3 text-center text-zinc-400">{m.pending_count}</td>
                                  <td className="py-3 pr-2">
                                    <div className="flex justify-end gap-1.5">
                                      {reviewable && m.status === 'pending' && (
                                        <>
                                          <button
                                            type="button"
                                            className="btn btn-sm"
                                            disabled={memberBusy}
                                            onClick={() => void handleReviewMember(m.id, 'approve')}
                                          >
                                            <Check className="w-3.5 h-3.5" />
                                            Approve
                                          </button>
                                          <button
                                            type="button"
                                            className="btn btn-sm btn-danger"
                                            disabled={memberBusy}
                                            onClick={() => void handleReviewMember(m.id, 'reject')}
                                          >
                                            <X className="w-3.5 h-3.5" />
                                            Reject
                                          </button>
                                        </>
                                      )}
                                      {reviewable && m.status === 'active' && (
                                        <button
                                          type="button"
                                          className="btn btn-sm btn-danger"
                                          disabled={memberBusy}
                                          onClick={() => void handleReviewMember(m.id, 'remove')}
                                        >
                                          Remove
                                        </button>
                                      )}
                                      {reviewable && m.status === 'removed' && (
                                        <button
                                          type="button"
                                          className="btn btn-sm"
                                          disabled={memberBusy}
                                          onClick={() => void handleReviewMember(m.id, 'approve')}
                                        >
                                          Re-approve
                                        </button>
                                      )}
                                      {!reviewable && <span className="text-xs text-zinc-500">—</span>}
                                    </div>
                                  </td>
                                </tr>
                              );
                            })}
                            {members.length === 0 && (
                              <tr>
                                <td colSpan={5} className="py-12 text-center text-zinc-500 text-sm">
                                  No members joined yet. Share the QR code above.
                                </td>
                              </tr>
                            )}
                          </tbody>
                        </table>
                      </div>
                    )}

                    {canManage && tab === 'audit' && (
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

                {canManage && (
                <div className="space-y-4">
                  <div className="glass rounded-3xl p-5 space-y-3 border border-amber-400/20">
                    <div className="flex items-center gap-2">
                      <ShieldCheck className="w-4 h-4 text-amber-300" />
                      <h3 className="text-sm font-semibold text-white">Approval rules</h3>
                    </div>
                    <label className="flex items-start justify-between gap-3 cursor-pointer">
                      <span>
                        <span className="block text-sm text-zinc-200">Approve new guests</span>
                        <span className="block text-xs text-zinc-400">New guests stay pending until a host or co-host approves them.</span>
                      </span>
                      <input
                        type="checkbox"
                        className="mt-1 w-4 h-4 accent-amber-400 shrink-0"
                        disabled={!canManage || savingRules}
                        checked={selectedEvent.require_member_approval === true}
                        onChange={(e) =>
                          void handleApprovalRules(e.target.checked, selectedEvent.require_upload_approval === true)
                        }
                      />
                    </label>
                    <label className="flex items-start justify-between gap-3 cursor-pointer">
                      <span>
                        <span className="block text-sm text-zinc-200">Approve guest uploads</span>
                        <span className="block text-xs text-zinc-400">Guest uploads stay out of the live gallery until approved.</span>
                      </span>
                      <input
                        type="checkbox"
                        className="mt-1 w-4 h-4 accent-amber-400 shrink-0"
                        disabled={!canManage || savingRules}
                        checked={selectedEvent.require_upload_approval === true}
                        onChange={(e) =>
                          void handleApprovalRules(selectedEvent.require_member_approval === true, e.target.checked)
                        }
                      />
                    </label>
                    {!canManage && (
                      <p className="text-xs text-zinc-500">Only the host or a co-host can change approval rules.</p>
                    )}
                  </div>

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

                  <div className="glass rounded-3xl p-5 space-y-2.5 border border-rose-500/15">
                    <div className="flex items-center justify-between gap-3">
                      <div>
                        <p className="text-sm font-semibold text-white">Danger zone</p>
                        <p className="text-xs text-zinc-400 mt-0.5">
                          {isHost
                            ? 'Permanently delete this event, its members, photo records and stored files from the cloud for everyone.'
                            : 'Only the event creator (host) can delete this event from the cloud.'}
                        </p>
                      </div>
                      <button
                        type="button"
                        disabled={!isHost || deletingEvent || !actorId}
                        onClick={() => setConfirmDeleteOpen(true)}
                        className="btn btn-sm btn-danger shrink-0 disabled:opacity-40 disabled:cursor-not-allowed"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                        {deletingEvent ? 'Deleting…' : 'Delete event'}
                      </button>
                    </div>
                  </div>
                </div>
                )}
              </div>
                </>
              )}
            </div>
          ) : (
            <div className="glass rounded-3xl flex flex-col items-center justify-center py-20 px-6 text-center">
              <div className="w-20 h-20 rounded-3xl bg-white/5 flex items-center justify-center mb-6">
                <Camera className="w-10 h-10 text-zinc-500" />
              </div>
              <h2 className="text-2xl font-bold text-white mb-2">
                {loadingEvents
                  ? 'Loading events…'
                  : events.length === 0
                  ? isHostAccount
                    ? 'No events yet'
                    : 'Join your first event'
                  : 'No Event Selected'}
              </h2>
              <p className="text-zinc-400 max-w-sm text-sm mb-6 leading-relaxed">
                {loadingEvents
                  ? 'Fetching your events from Cloudflare.'
                  : events.length === 0
                  ? isHostAccount
                    ? 'Create your first event to generate an invite QR code and start collecting photos.'
                    : "Enter the invite code from your host in the 'Join an event' panel. Once you join, the event's shared gallery appears here."
                  : 'Select an event from the sidebar to open its shared gallery.'}
              </p>
              {!loadingEvents && isHostAccount && (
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

      {showCreateModal && isHostAccount && (
        <CreateEventModal onClose={() => setShowCreateModal(false)} onCreate={handleCreateEvent} />
      )}

      <AnimatePresence>
        {confirmDeleteOpen && selectedEvent && (
          <motion.div
            key="delete-event-modal"
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            className="fixed inset-0 z-50 flex items-center justify-center p-5 bg-black/75 backdrop-blur-md"
            onClick={() => {
              if (!deletingEvent) setConfirmDeleteOpen(false);
            }}
          >
            <motion.div
              initial={{ opacity: 0, y: 16, scale: 0.97 }}
              animate={{ opacity: 1, y: 0, scale: 1 }}
              exit={{ opacity: 0, y: 12, scale: 0.97 }}
              transition={{ type: 'spring', stiffness: 320, damping: 28 }}
              className="glass-strong w-full max-w-md rounded-3xl p-6 shadow-2xl border border-rose-500/25"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="flex items-start gap-3">
                <div className="w-10 h-10 rounded-2xl bg-rose-500/15 border border-rose-500/25 flex items-center justify-center text-rose-400 shrink-0">
                  <Trash2 className="w-5 h-5" />
                </div>
                <div>
                  <h2 className="text-lg font-semibold text-white">Delete event for everyone?</h2>
                  <p className="text-xs text-zinc-400 mt-1">
                    {selectedEvent.name}
                  </p>
                </div>
              </div>
              <p className="text-sm text-zinc-300 leading-relaxed mt-4">
                This permanently removes the event, every member, every photo record and every stored photo
                file from cloud storage. Guests will no longer see this event or its gallery. This
                cannot be undone.
              </p>
              <div className="mt-6 flex items-center justify-end gap-2">
                <button
                  type="button"
                  className="btn"
                  disabled={deletingEvent}
                  onClick={() => setConfirmDeleteOpen(false)}
                >
                  Cancel
                </button>
                <button
                  type="button"
                  className="btn bg-rose-500/20 border-rose-500/40 text-rose-300 hover:bg-rose-500/30 disabled:opacity-60 disabled:pointer-events-none"
                  disabled={deletingEvent || !isHost}
                  onClick={() => void handleDeleteEvent()}
                >
                  <Trash2 className="w-3.5 h-3.5" />
                  {deletingEvent ? 'Deleting from cloud…' : 'Delete permanently'}
                </button>
              </div>
            </motion.div>
          </motion.div>
        )}
      </AnimatePresence>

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
