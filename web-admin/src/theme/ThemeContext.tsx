import { createContext, useContext, useState, ReactNode } from 'react';

export type ShaderPreset = {
  id: string;
  name: string;
  bg: string;
  orb1: string;
  orb2: string;
  orb3: string;
  accent: string;
  ring: string;
  badge: string;
  dot: string;
};

export const SHADER_PRESETS: Record<string, ShaderPreset> = {
  aurora: {
    id: 'aurora',
    name: 'Obsidian Aurora',
    bg: 'bg-[#07090e]',
    orb1: 'bg-indigo-600/30',
    orb2: 'bg-cyan-500/25',
    orb3: 'bg-violet-600/25',
    accent: 'from-indigo-500 to-cyan-400',
    ring: 'ring-indigo-500/50',
    badge: 'bg-indigo-500/15 text-indigo-300 border-indigo-500/30',
    dot: 'bg-indigo-400',
  },
  cyber: {
    id: 'cyber',
    name: 'Cyber Cyan',
    bg: 'bg-[#050b0f]',
    orb1: 'bg-cyan-500/30',
    orb2: 'bg-emerald-500/20',
    orb3: 'bg-sky-600/25',
    accent: 'from-cyan-400 to-emerald-400',
    ring: 'ring-cyan-500/50',
    badge: 'bg-cyan-500/15 text-cyan-300 border-cyan-500/30',
    dot: 'bg-cyan-400',
  },
  rose: {
    id: 'rose',
    name: 'Midnight Rose',
    bg: 'bg-[#0d070c]',
    orb1: 'bg-rose-600/25',
    orb2: 'bg-fuchsia-600/20',
    orb3: 'bg-amber-500/15',
    accent: 'from-rose-400 to-fuchsia-400',
    ring: 'ring-rose-500/50',
    badge: 'bg-rose-500/15 text-rose-300 border-rose-500/30',
    dot: 'bg-rose-400',
  },
  minimal: {
    id: 'minimal',
    name: 'Minimal Dark',
    bg: 'bg-[#09090b]',
    orb1: 'bg-zinc-600/20',
    orb2: 'bg-slate-600/15',
    orb3: 'bg-zinc-700/15',
    accent: 'from-zinc-200 to-zinc-400',
    ring: 'ring-zinc-400/50',
    badge: 'bg-zinc-500/15 text-zinc-300 border-zinc-500/30',
    dot: 'bg-zinc-300',
  },
};

type ThemeContextType = {
  theme: ShaderPreset;
  setTheme: (id: string) => void;
  glowIntensity: number;
  setGlowIntensity: (val: number) => void;
  gridDensity: 'compact' | 'cozy' | 'spacious';
  setGridDensity: (val: 'compact' | 'cozy' | 'spacious') => void;
};

const ThemeContext = createContext<ThemeContextType | undefined>(undefined);

export function ThemeProvider({ children }: { children: ReactNode }) {
  const [shaderId, setShaderId] = useState('aurora');
  const [glowIntensity, setGlowIntensity] = useState(85);
  const [gridDensity, setGridDensity] = useState<'compact' | 'cozy' | 'spacious'>('cozy');

  const theme = SHADER_PRESETS[shaderId] || SHADER_PRESETS.aurora;

  return (
    <ThemeContext.Provider value={{ theme, setTheme: setShaderId, glowIntensity, setGlowIntensity, gridDensity, setGridDensity }}>
      {children}
    </ThemeContext.Provider>
  );
}

export const useTheme = () => {
  const context = useContext(ThemeContext);
  if (!context) throw new Error('useTheme must be used within a ThemeProvider');
  return context;
};
