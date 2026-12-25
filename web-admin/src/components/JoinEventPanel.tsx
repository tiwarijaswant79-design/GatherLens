import { FormEvent, useState } from 'react';
import { QrCode } from 'lucide-react';
import { inviteCodeFromInput } from '../lib/cloudflare';

interface JoinEventPanelProps {
  defaultName: string;
  onJoin: (inviteCode: string, displayName: string) => Promise<void>;
}

/** Lets customers (and hosts joining someone else's event) enter an invite code from the website. */
export function JoinEventPanel({ defaultName, onJoin }: JoinEventPanelProps) {
  const [code, setCode] = useState('');
  const [displayName, setDisplayName] = useState(defaultName);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setError(null);
    const inviteCode = inviteCodeFromInput(code);
    const cleanName = displayName.trim();
    if (!inviteCode) {
      setError('Enter the invite code shared by your host.');
      return;
    }
    if (!cleanName) {
      setError('Enter the name you want shown on your photos.');
      return;
    }
    setBusy(true);
    try {
      await onJoin(inviteCode, cleanName);
      setCode('');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not join that event. Check the invite code and try again.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <form className="glass rounded-2xl p-4 space-y-3" onSubmit={handleSubmit}>
      <div className="flex items-center gap-2.5">
        <div className="w-8 h-8 rounded-lg bg-cyan-500/15 text-cyan-300 flex items-center justify-center shrink-0">
          <QrCode className="w-4 h-4" />
        </div>
        <div className="min-w-0">
          <h3 className="text-sm font-semibold text-white leading-tight">Join an event</h3>
          <p className="text-[11px] text-zinc-400 mt-0.5">Got an invite code from your host?</p>
        </div>
      </div>

      <div className="space-y-1">
        <label htmlFor="join-code" className="text-[11px] font-medium text-zinc-400 ml-0.5">
          Invite code
        </label>
        <input
          id="join-code"
          className="input mono"
          placeholder="Paste code or invite link"
          value={code}
          onChange={(e) => setCode(e.target.value)}
          disabled={busy}
          autoComplete="off"
          autoCapitalize="none"
          spellCheck={false}
        />
      </div>

      <div className="space-y-1">
        <label htmlFor="join-name" className="text-[11px] font-medium text-zinc-400 ml-0.5">
          Your name for this event
        </label>
        <input
          id="join-name"
          className="input"
          placeholder="e.g. Priya"
          value={displayName}
          onChange={(e) => setDisplayName(e.target.value)}
          disabled={busy}
          autoComplete="name"
        />
      </div>

      {error && (
        <div role="alert" className="p-2.5 rounded-lg bg-rose-500/10 border border-rose-500/20 text-rose-300 text-[11px] leading-relaxed">
          {error}
        </div>
      )}

      <button type="submit" disabled={busy} className="btn btn-primary w-full py-2.5">
        {busy ? 'Joining…' : 'Join event'}
      </button>
    </form>
  );
}
