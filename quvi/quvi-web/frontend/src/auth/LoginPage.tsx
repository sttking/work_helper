import { useEffect, useRef, type ReactNode } from 'react';
import { loadQrcode } from '../libs';
import { Logo } from '../components/Logo';

/**
 * web_quvi's shell for the steps right after a password (second factor, its enrolment, recovery codes, a forced
 * password change) and for consent — the same card as sign-in, so a changed shell does not read as a failed sign-in.
 */
export function LoginPage({ children, testId }: { children: ReactNode; testId?: string }) {
  return (
    <main className="login-page" data-testid={testId}>
      <div className="bg-pattern" aria-hidden="true">
        <div className="circle-1" />
        <div className="circle-2" />
      </div>
      <div className="login-wrapper">
        <div className="login-card">
          <div className="login-header">
            <Logo className="login-logo" />
          </div>
          {children}
        </div>
      </div>
    </main>
  );
}

type QrFactory = (type: number, level: string) => {
  addData(data: string): void;
  make(): void;
  createSvgTag(opts: { cellSize: number; margin: number; scalable: boolean }): string;
};

/** The enrolment QR, drawn in the browser — the secret is not sent anywhere again, and no outside service draws it. */
export function EnrollQr({ uri }: { uri: string }) {
  const host = useRef<HTMLDivElement>(null);
  useEffect(() => {
    let live = true;
    loadQrcode().then((lib) => {
      if (!live || !host.current) return;
      const qr = (lib as QrFactory)(0, 'M');
      qr.addData(uri);
      qr.make();
      host.current.innerHTML = qr.createSvgTag({ cellSize: 4, margin: 2, scalable: true });
    }, () => undefined);
    return () => {
      live = false;
    };
  }, [uri]);
  return <div className="login-qr" ref={host} data-testid="enroll-qr" />;
}
