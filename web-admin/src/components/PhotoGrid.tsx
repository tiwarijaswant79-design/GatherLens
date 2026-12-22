import { Eye, EyeOff, RotateCcw, Trash2 } from 'lucide-react';
import { MemberDto, PhotoDto } from '../lib/supabase';

interface PhotoGridProps {
  photos: PhotoDto[];
  membersById: Map<string, MemberDto>;
  thumbUrls: Record<string, string>;
  canModerate: boolean;
  busyPhotoId: string | null;
  onModerate: (photoId: string, action: 'hide' | 'remove' | 'restore') => void;
}

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function PhotoGrid({
  photos,
  membersById,
  thumbUrls,
  canModerate,
  busyPhotoId,
  onModerate,
}: PhotoGridProps) {
  if (photos.length === 0) {
    return (
      <div className="card" style={{ textAlign: 'center', color: 'var(--text-lo)', padding: 36 }}>
        No photos in this filter yet.
      </div>
    );
  }

  return (
    <div className="photo-grid">
      {photos.map((photo) => {
        const author = membersById.get(photo.member_id)?.display_name ?? 'Guest';
        const thumb = thumbUrls[photo.id];
        const busy = busyPhotoId === photo.id;
        return (
          <div key={photo.id} className="photo-card">
            {thumb ? (
              <img src={thumb} alt={`Photo by ${author}`} className="photo-thumb" loading="lazy" />
            ) : (
              <div
                className="photo-thumb"
                style={{ display: 'flex', alignItems: 'center', justifyContent: 'center', color: 'var(--text-lo)', fontSize: 12 }}
              >
                Loading preview…
              </div>
            )}
            <div style={{ padding: 12, display: 'flex', flexDirection: 'column', gap: 8 }}>
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
                <span style={{ fontSize: 13, fontWeight: 600, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                  {author}
                </span>
                <span
                  className={`badge ${
                    photo.status === 'confirmed'
                      ? 'badge-live'
                      : photo.status === 'hidden'
                      ? 'badge-amber'
                      : 'badge-danger'
                  }`}
                >
                  {photo.status}
                </span>
              </div>

              <div style={{ fontSize: 11, color: 'var(--text-lo)', display: 'flex', justifyContent: 'space-between' }}>
                <span>{photo.width}×{photo.height}</span>
                <span>{formatBytes(photo.bytes)}</span>
              </div>

              {canModerate && (
                <div style={{ display: 'flex', gap: 6, marginTop: 4 }}>
                  {photo.status === 'confirmed' ? (
                    <button
                      type="button"
                      className="btn btn-sm"
                      style={{ flex: 1 }}
                      disabled={busy}
                      onClick={() => onModerate(photo.id, 'hide')}
                    >
                      <EyeOff size={13} />
                      Hide
                    </button>
                  ) : (
                    <button
                      type="button"
                      className="btn btn-sm"
                      style={{ flex: 1 }}
                      disabled={busy}
                      onClick={() => onModerate(photo.id, 'restore')}
                    >
                      {photo.status === 'hidden' ? <Eye size={13} /> : <RotateCcw size={13} />}
                      Restore
                    </button>
                  )}
                  {photo.status !== 'removed' && (
                    <button
                      type="button"
                      className="btn btn-sm btn-danger"
                      disabled={busy}
                      onClick={() => onModerate(photo.id, 'remove')}
                      title="Remove photo"
                    >
                      <Trash2 size={13} />
                    </button>
                  )}
                </div>
              )}
            </div>
          </div>
        );
      })}
    </div>
  );
}
