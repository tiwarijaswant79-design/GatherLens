import { useState, FormEvent } from 'react';
import { X } from 'lucide-react';
import { CreateEventInput } from '../lib/cloudflare';

interface CreateEventModalProps {
  onClose: () => void;
  onCreate: (input: CreateEventInput) => Promise<void>;
}

export function CreateEventModal({ onClose, onCreate }: CreateEventModalProps) {
  const [name, setName] = useState('');
  const [hostName, setHostName] = useState('Admin');
  const [retentionDays, setRetentionDays] = useState<30 | 90 | 365>(90);
  const [downloadPolicy, setDownloadPolicy] = useState<'originals' | 'thumbnails' | 'none'>('originals');
  const [aiOptIn, setAiOptIn] = useState(false);
  const [momentsRaw, setMomentsRaw] = useState('Arrivals, Main Event, Candid');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!name.trim()) {
      setError('Event name is required.');
      return;
    }
    setSubmitting(true);
    setError(null);
    try {
      await onCreate({
        name: name.trim(),
        hostName: hostName.trim() || 'Admin',
        startAtIso: new Date().toISOString(),
        endAtIso: null,
        retentionDays,
        downloadPolicy,
        aiOptIn,
        moments: momentsRaw
          .split(',')
          .map((s) => s.trim())
          .filter(Boolean),
      });
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create event');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <form className="modal" onClick={(e) => e.stopPropagation()} onSubmit={handleSubmit}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 18 }}>
          <h2 style={{ margin: 0, fontSize: 18 }}>Create Event</h2>
          <button type="button" className="btn btn-sm" onClick={onClose} aria-label="Close">
            <X size={16} />
          </button>
        </div>

        <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
          <div className="field">
            <label htmlFor="ev-name">Event Name</label>
            <input
              id="ev-name"
              className="input"
              placeholder="e.g. Summer Offsite 2026"
              maxLength={80}
              value={name}
              onChange={(e) => setName(e.target.value)}
              autoFocus
            />
          </div>

          <div className="field">
            <label htmlFor="ev-host">Host Display Name</label>
            <input
              id="ev-host"
              className="input"
              placeholder="Admin"
              maxLength={60}
              value={hostName}
              onChange={(e) => setHostName(e.target.value)}
            />
          </div>

          <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 12 }}>
            <div className="field">
              <label htmlFor="ev-retention">Retention</label>
              <select
                id="ev-retention"
                className="input"
                value={retentionDays}
                onChange={(e) => setRetentionDays(Number(e.target.value) as 30 | 90 | 365)}
              >
                <option value={30}>30 days</option>
                <option value={90}>90 days</option>
                <option value={365}>365 days</option>
              </select>
            </div>

            <div className="field">
              <label htmlFor="ev-download">Guest Downloads</label>
              <select
                id="ev-download"
                className="input"
                value={downloadPolicy}
                onChange={(e) => setDownloadPolicy(e.target.value as 'originals' | 'thumbnails' | 'none')}
              >
                <option value="originals">Originals</option>
                <option value="thumbnails">Thumbnails only</option>
                <option value="none">Disabled</option>
              </select>
            </div>
          </div>

          <div className="field">
            <label htmlFor="ev-moments">Moments (comma-separated)</label>
            <input
              id="ev-moments"
              className="input"
              value={momentsRaw}
              onChange={(e) => setMomentsRaw(e.target.value)}
            />
          </div>

          <label style={{ display: 'flex', alignItems: 'center', gap: 10, fontSize: 13, cursor: 'pointer' }}>
            <input type="checkbox" checked={aiOptIn} onChange={(e) => setAiOptIn(e.target.checked)} />
            <span>Enable opt-in AI grouping</span>
          </label>

          {error && (
            <div className="badge badge-danger" style={{ padding: '10px 12px', borderRadius: 10, justifyContent: 'flex-start' }}>
              {error}
            </div>
          )}

          <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 10, marginTop: 6 }}>
            <button type="button" className="btn" onClick={onClose}>
              Cancel
            </button>
            <button type="submit" className="btn btn-primary" disabled={submitting}>
              {submitting ? 'Creating…' : 'Create & Generate QR'}
            </button>
          </div>
        </div>
      </form>
    </div>
  );
}
