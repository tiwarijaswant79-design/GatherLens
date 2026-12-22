import { useEffect, useRef, useState } from 'react';
import QRCode from 'qrcode';
import { Check, Copy, Download, Maximize2, QrCode, X } from 'lucide-react';
import { buildInviteUri } from '../lib/supabase';

interface QrCardProps {
  eventName: string;
  joinToken: string;
  supabaseUrl: string;
  supabaseAnonKey: string;
}

export function QrCard({ eventName, joinToken, supabaseUrl, supabaseAnonKey }: QrCardProps) {
  const [dataUrl, setDataUrl] = useState<string>('');
  const [copied, setCopied] = useState(false);
  const [fullscreen, setFullscreen] = useState(false);
  const timerRef = useRef<number | null>(null);

  const inviteUri = buildInviteUri(joinToken, supabaseUrl, supabaseAnonKey);

  useEffect(() => {
    let active = true;
    QRCode.toDataURL(inviteUri, {
      width: 640,
      margin: 2,
      errorCorrectionLevel: 'M',
      color: {
        dark: '#0E0F12',
        light: '#FFFFFF',
      },
    })
      .then((url) => {
        if (active) setDataUrl(url);
      })
      .catch(() => {
        if (active) setDataUrl('');
      });
    return () => {
      active = false;
    };
  }, [inviteUri]);

  useEffect(() => {
    return () => {
      if (timerRef.current) window.clearTimeout(timerRef.current);
    };
  }, []);

  const copyUri = async () => {
    await navigator.clipboard.writeText(inviteUri);
    setCopied(true);
    if (timerRef.current) window.clearTimeout(timerRef.current);
    timerRef.current = window.setTimeout(() => setCopied(false), 2000);
  };

  const downloadPng = () => {
    if (!dataUrl) return;
    const a = document.createElement('a');
    a.href = dataUrl;
    const slug = eventName.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') || 'event';
    a.download = `gatherlens-${slug}-qr.png`;
    a.click();
  };

  return (
    <>
      <div className="card" style={{ display: 'flex', flexWrap: 'wrap', gap: 24, alignItems: 'center' }}>
        <div
          style={{
            background: '#fff',
            padding: 12,
            borderRadius: 14,
            width: 200,
            height: 200,
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            flexShrink: 0,
          }}
        >
          {dataUrl ? (
            <img src={dataUrl} alt={`QR code for ${eventName}`} style={{ width: '100%', height: '100%', display: 'block' }} />
          ) : (
            <QrCode size={48} color="#0E0F12" />
          )}
        </div>

        <div style={{ flex: 1, minWidth: 240, display: 'flex', flexDirection: 'column', gap: 12 }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
            <span className="badge badge-teal">Zero-config Guest Join</span>
            <span className="badge mono">Token: {joinToken}</span>
          </div>

          <div>
            <h3 style={{ margin: 0, fontSize: 18 }}>Guest Invite QR Code</h3>
            <p style={{ margin: '6px 0 0', fontSize: 13, color: 'var(--text-lo)', lineHeight: 1.5 }}>
              Guests scan this in the GatherLens app and enter only their display name. Supabase URL and anon key are embedded automatically.
            </p>
          </div>

          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            <button type="button" className="btn btn-primary" onClick={() => setFullscreen(true)}>
              <Maximize2 size={15} />
              Show Fullscreen QR
            </button>
            <button type="button" className="btn" onClick={downloadPng} disabled={!dataUrl}>
              <Download size={15} />
              Download PNG
            </button>
            <button type="button" className="btn" onClick={copyUri}>
              {copied ? <Check size={15} color="var(--live)" /> : <Copy size={15} />}
              {copied ? 'Copied Invite URI' : 'Copy Invite URI'}
            </button>
          </div>
        </div>
      </div>

      {fullscreen && (
        <div className="modal-backdrop" onClick={() => setFullscreen(false)}>
          <div
            className="card"
            onClick={(e) => e.stopPropagation()}
            style={{
              maxWidth: 460,
              width: '100%',
              textAlign: 'center',
              display: 'flex',
              flexDirection: 'column',
              alignItems: 'center',
              gap: 16,
              padding: 28,
            }}
          >
            <div style={{ width: '100%', display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <span className="badge badge-amber">Scan with GatherLens</span>
              <button type="button" className="btn btn-sm" onClick={() => setFullscreen(false)} aria-label="Close">
                <X size={16} />
              </button>
            </div>
            <h2 style={{ margin: 0, fontSize: 22 }}>{eventName}</h2>
            <div style={{ background: '#fff', padding: 16, borderRadius: 16, width: '100%', maxWidth: 340 }}>
              {dataUrl && <img src={dataUrl} alt="Fullscreen Event QR" style={{ width: '100%', display: 'block' }} />}
            </div>
            <p style={{ margin: 0, fontSize: 13, color: 'var(--text-lo)' }}>
              Open GatherLens → Join Event → Scan QR. No Supabase setup needed on guest phones.
            </p>
          </div>
        </div>
      )}
    </>
  );
}
