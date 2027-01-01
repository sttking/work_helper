import { useEffect, useState } from 'react';
import { AnnouncementBanner } from '../components/AnnouncementBanner';
import { getAnnouncement, type Announcement } from './api';

// web_quvi announcement-banner.js 와 같은 열쇠·값 — 닫은 공지의 updatedAt 하나만 기억한다.
const DISMISSED_KEY = 'announcementDismissed';

function dismissedAt(): string | null {
  try {
    return window.localStorage.getItem(DISMISSED_KEY);
  } catch {
    return null;
  }
}

/**
 * The live Announcement over every screen of the frame. Read once when the frame loads; a dismissal is remembered in the
 * browser by the Announcement's `updatedAt`, so a changed one shows again. The server keeps no record of who closed it.
 */
export function ShellAnnouncement() {
  const [shown, setShown] = useState<Announcement | null>(null);

  useEffect(() => {
    let live = true;
    getAnnouncement().then((a) => {
      if (!live || !a?.message) return;
      if (a.updatedAt !== undefined && dismissedAt() === a.updatedAt) return;
      setShown(a);
    // 공지를 못 읽었다고 화면이 알릴 일은 아니다 — 띠가 안 설 뿐이다.
    }, () => undefined);
    return () => {
      live = false;
    };
  }, []);

  if (!shown?.message) return null;
  const dismiss = () => {
    try {
      if (shown.updatedAt !== undefined) window.localStorage.setItem(DISMISSED_KEY, shown.updatedAt);
    } catch {
      // 저장할 수 없는 브라우저는 이 화면에서만 닫힌다.
    }
    setShown(null);
  };
  return <AnnouncementBanner message={shown.message} level={shown.level} expiresAt={shown.expiresAt} onDismiss={dismiss} />;
}
