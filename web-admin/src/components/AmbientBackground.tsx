import { useTheme } from '../theme/ThemeContext';

export function AmbientBackground() {
  const { theme, glowIntensity } = useTheme();

  return (
    <div className="fixed inset-0 pointer-events-none overflow-hidden z-0">
      <div
        className={`orb-1 absolute -top-[18%] -left-[12%] w-[55vw] h-[55vw] rounded-full blur-[120px] transition-colors duration-1000 ${theme.orb1}`}
        style={{ opacity: glowIntensity / 100 }}
      />
      <div
        className={`orb-2 absolute -bottom-[20%] -right-[10%] w-[50vw] h-[50vw] rounded-full blur-[130px] transition-colors duration-1000 ${theme.orb2}`}
        style={{ opacity: glowIntensity / 100 }}
      />
      <div
        className={`orb-3 absolute top-[28%] left-[32%] w-[38vw] h-[38vw] rounded-full blur-[110px] transition-colors duration-1000 ${theme.orb3}`}
        style={{ opacity: (glowIntensity / 100) * 0.85 }}
      />
      <div className="absolute inset-0 noise-overlay opacity-40" />
    </div>
  );
}
