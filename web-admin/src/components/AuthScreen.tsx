import { FormEvent, useState } from 'react';
import { Camera, Check, Eye, EyeOff, ShieldCheck, Users } from 'lucide-react';
import {
  AccountType,
  AmplifyAdminClient,
  BackendConfig,
  normalizeBackendUrl,
} from '../lib/amplify';
import { AmbientBackground } from './AmbientBackground';
import { useTheme } from '../theme/ThemeContext';

interface AuthScreenProps {
  defaultUrl: string;
  defaultKey: string;
  onAuthenticated: (config: BackendConfig) => void;
}

type AuthMode = 'signin' | 'signup';

const ROLE_OPTIONS: { type: AccountType; title: string; description: string; icon: typeof ShieldCheck }[] = [
  {
    type: 'host',
    title: 'Host / Admin',
    description: 'Create events, share invite codes, approve guests and manage the gallery.',
    icon: ShieldCheck,
  },
  {
    type: 'guest',
    title: 'Guest / Customer',
    description: 'Join events with an invite code and view the shared gallery.',
    icon: Users,
  },
];

export function AuthScreen({ defaultUrl, defaultKey, onAuthenticated }: AuthScreenProps) {
  const { theme } = useTheme();
  const needsBackend = !defaultUrl.trim() || !defaultKey.trim();

  const [mode, setMode] = useState<AuthMode>('signin');
  const [accountType, setAccountType] = useState<AccountType>('host');
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [url, setUrl] = useState(defaultUrl);
  const [anonKey, setAnonKey] = useState(defaultKey);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const switchMode = (next: AuthMode) => {
    if (busy || next === mode) return;
    setMode(next);
    setError(null);
    setConfirmPassword('');
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setError(null);

    const normalized = normalizeBackendUrl(url);
    const cleanKey = anonKey.trim();
    const cleanEmail = email.trim();
    if (!normalized) {
      setError('Enter a valid https Amplify backend URL.');
      return;
    }
    if (!cleanKey) {
      setError('Enter the publishable key for this backend.');
      return;
    }
    if (!cleanEmail) {
      setError('Enter your email address.');
      return;
    }
    if (!password) {
      setError('Enter your password.');
      return;
    }

    if (mode === 'signup') {
      const cleanName = name.trim();
      if (cleanName.length < 2) {
        setError('Enter your full name so hosts and guests know who you are.');
        return;
      }
      if (password.length < 8) {
        setError('Choose a password with at least 8 characters.');
        return;
      }
      if (password !== confirmPassword) {
        setError("Those passwords don't match. Please re-enter them.");
        return;
      }
      setBusy(true);
      try {
        const client = new AmplifyAdminClient({ url: normalized, anonKey: cleanKey });
        await client.signUp(cleanEmail, password, cleanName, accountType);
        onAuthenticated({
          url: normalized,
          anonKey: cleanKey,
          ...(client.userId ? { userId: client.userId } : {}),
          accountType: client.accountType,
          name: client.displayName || cleanName,
        });
      } catch (err) {
        setError(err instanceof Error ? err.message : 'Could not create your account. Please try again.');
      } finally {
        setBusy(false);
      }
      return;
    }

    setBusy(true);
    try {
      const client = new AmplifyAdminClient({ url: normalized, anonKey: cleanKey });
      await client.signIn(cleanEmail, password);
      onAuthenticated({
        url: normalized,
        anonKey: cleanKey,
        ...(client.userId ? { userId: client.userId } : {}),
        accountType: client.accountType,
        ...(client.displayName ? { name: client.displayName } : {}),
      });
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not sign in. Check your email and password.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className={`min-h-screen relative flex items-center justify-center p-4 sm:p-6 ${theme.bg}`}>
      <AmbientBackground />
      <div className="relative z-10 w-full max-w-lg space-y-5">
        <div className="flex items-center justify-center gap-3">
          <div className={`w-12 h-12 rounded-2xl bg-gradient-to-br ${theme.accent} p-[1px] shadow-lg shrink-0`}>
            <div className="w-full h-full bg-[#090b12] rounded-[15px] flex items-center justify-center">
              <Camera className="w-6 h-6 text-white" />
            </div>
          </div>
          <div>
            <h1 className="text-2xl font-bold text-white tracking-tight leading-none">GatherLens</h1>
            <p className="text-xs text-zinc-400 mt-1.5">Everyone shoots. One album. Host and guest access in one place.</p>
          </div>
        </div>

        <form
          className="glass-strong w-full p-6 sm:p-8 rounded-3xl space-y-5 shadow-2xl"
          onSubmit={handleSubmit}
        >
          <div>
            <h2 className="text-xl font-bold text-white tracking-tight">
              {mode === 'signin' ? 'Welcome back' : 'Create your account'}
            </h2>
            <p className="text-sm text-zinc-400 mt-1 leading-relaxed">
              {mode === 'signin'
                ? 'Sign in to host events or open galleries you have joined.'
                : 'Register right here on the website. Choose how you want to use GatherLens.'}
            </p>
          </div>

          <div
            className="grid grid-cols-2 gap-1 p-1 rounded-xl bg-white/[0.04] border border-white/[0.06]"
            role="tablist"
            aria-label="Account access"
          >
            {(['signin', 'signup'] as const).map((item) => (
              <button
                key={item}
                type="button"
                role="tab"
                aria-selected={mode === item}
                disabled={busy}
                onClick={() => switchMode(item)}
                className={`px-3 py-2 rounded-lg text-sm font-medium transition-all disabled:opacity-60 ${
                  mode === item ? 'bg-white/[0.12] text-white shadow-sm' : 'text-zinc-400 hover:text-zinc-200'
                }`}
              >
                {item === 'signin' ? 'Sign in' : 'Create account'}
              </button>
            ))}
          </div>

          {mode === 'signup' && (
            <fieldset className="space-y-2">
              <legend className="text-xs font-medium text-zinc-400 mb-1.5">I am registering as</legend>
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                {ROLE_OPTIONS.map((option) => {
                  const Icon = option.icon;
                  const selected = accountType === option.type;
                  return (
                    <button
                      key={option.type}
                      type="button"
                      aria-pressed={selected}
                      disabled={busy}
                      onClick={() => setAccountType(option.type)}
                      className={`text-left rounded-2xl border p-3.5 transition-all disabled:opacity-60 ${
                        selected
                          ? 'border-white/30 bg-white/[0.09] ring-1 ring-white/15'
                          : 'border-white/[0.08] bg-white/[0.03] hover:bg-white/[0.06]'
                      }`}
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span
                          className={`w-8 h-8 rounded-lg flex items-center justify-center ${
                            option.type === 'host'
                              ? 'bg-amber-500/15 text-amber-300'
                              : 'bg-cyan-500/15 text-cyan-300'
                          }`}
                        >
                          <Icon className="w-4 h-4" />
                        </span>
                        {selected && (
                          <span className="w-5 h-5 rounded-full bg-white text-zinc-950 flex items-center justify-center">
                            <Check className="w-3 h-3" />
                          </span>
                        )}
                      </div>
                      <span className="block text-sm font-semibold text-white mt-2.5">{option.title}</span>
                      <span className="block text-[11px] text-zinc-400 leading-relaxed mt-1">{option.description}</span>
                    </button>
                  );
                })}
              </div>
            </fieldset>
          )}

          <div className="space-y-3.5">
            {mode === 'signup' && (
              <div className="space-y-1.5">
                <label htmlFor="auth-name" className="text-xs font-medium text-zinc-400 ml-1">
                  Full name
                </label>
                <input
                  id="auth-name"
                  className="input"
                  placeholder="e.g. Priya Sharma"
                  autoComplete="name"
                  required
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                />
              </div>
            )}

            <div className="space-y-1.5">
              <label htmlFor="auth-email" className="text-xs font-medium text-zinc-400 ml-1">
                Email
              </label>
              <input
                id="auth-email"
                className="input"
                type="email"
                placeholder="you@example.com"
                autoComplete="email"
                required
                value={email}
                onChange={(e) => setEmail(e.target.value)}
              />
            </div>

            <div className="space-y-1.5">
              <label htmlFor="auth-password" className="text-xs font-medium text-zinc-400 ml-1">
                {mode === 'signup' ? 'Password (8 characters or more)' : 'Password'}
              </label>
              <div className="relative">
                <input
                  id="auth-password"
                  className="input pr-11"
                  type={showPassword ? 'text' : 'password'}
                  placeholder={mode === 'signup' ? 'Create a password' : 'Your password'}
                  autoComplete={mode === 'signup' ? 'new-password' : 'current-password'}
                  minLength={mode === 'signup' ? 8 : undefined}
                  required
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                />
                <button
                  type="button"
                  aria-label={showPassword ? 'Hide password' : 'Show password'}
                  onClick={() => setShowPassword((prev) => !prev)}
                  className="absolute right-2 top-1/2 -translate-y-1/2 p-2 rounded-lg text-zinc-400 hover:text-white hover:bg-white/10 transition-colors"
                >
                  {showPassword ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
                </button>
              </div>
            </div>

            {mode === 'signup' && (
              <div className="space-y-1.5">
                <label htmlFor="auth-confirm" className="text-xs font-medium text-zinc-400 ml-1">
                  Confirm password
                </label>
                <input
                  id="auth-confirm"
                  className="input"
                  type={showPassword ? 'text' : 'password'}
                  placeholder="Type it once more"
                  autoComplete="new-password"
                  required
                  value={confirmPassword}
                  onChange={(e) => setConfirmPassword(e.target.value)}
                />
              </div>
            )}
          </div>

          {needsBackend && (
            <div className="rounded-2xl border border-amber-400/20 bg-amber-500/[0.06] p-4 space-y-3">
              <p className="text-xs text-amber-200/90 leading-relaxed">
                This preview build isn't connected to a server yet. Enter the backend URL and publishable key once
                to continue.
              </p>
              <div className="space-y-1.5">
                <label htmlFor="sb-url" className="text-xs font-medium text-zinc-400 ml-1">
                  Amplify backend URL
                </label>
                <input
                  id="sb-url"
                  className="input mono"
                  placeholder="https://your-backend-url"
                  value={url}
                  onChange={(e) => setUrl(e.target.value)}
                />
              </div>
              <div className="space-y-1.5">
                <label htmlFor="sb-key" className="text-xs font-medium text-zinc-400 ml-1">
                  Anon / Publishable key
                </label>
                <input
                  id="sb-key"
                  type="password"
                  className="input mono"
                  placeholder="eyJhbGciOiJIUzI1NiIs..."
                  value={anonKey}
                  onChange={(e) => setAnonKey(e.target.value)}
                />
              </div>
            </div>
          )}

          {error && (
            <div
              role="alert"
              className="p-3 rounded-xl bg-rose-500/10 border border-rose-500/20 text-rose-300 text-xs leading-relaxed"
            >
              {error}
            </div>
          )}

          <button
            type="submit"
            disabled={busy}
            className={`w-full py-3 rounded-xl font-semibold text-white bg-gradient-to-r ${theme.accent} hover:brightness-110 transition-all shadow-lg disabled:opacity-60 disabled:cursor-not-allowed`}
          >
            {busy
              ? mode === 'signup'
                ? 'Creating your account…'
                : 'Signing in…'
              : mode === 'signup'
              ? accountType === 'host'
                ? 'Create host account'
                : 'Create guest account'
              : 'Sign in'}
          </button>

          <p className="text-center text-xs text-zinc-400">
            {mode === 'signin' ? (
              <>
                New to GatherLens?{' '}
                <button
                  type="button"
                  className="font-medium text-white hover:underline underline-offset-2"
                  onClick={() => switchMode('signup')}
                >
                  Create an account
                </button>
              </>
            ) : (
              <>
                Already registered?{' '}
                <button
                  type="button"
                  className="font-medium text-white hover:underline underline-offset-2"
                  onClick={() => switchMode('signin')}
                >
                  Sign in instead
                </button>
              </>
            )}
          </p>
        </form>

        <p className="text-center text-[11px] text-zinc-500 leading-relaxed px-4">
          Guests and hosts use the same account in the GatherLens Android app to shoot photos and follow event
          galleries. Host accounts can create and manage events here.
        </p>
      </div>
    </div>
  );
}
