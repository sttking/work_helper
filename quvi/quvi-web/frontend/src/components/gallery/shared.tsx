import type { CSSProperties, ReactNode } from 'react';
import { AnnouncementBanner } from '../AnnouncementBanner';
import { AskQuestion, type AskQuestionItem } from '../AskQuestion';
import { AttachmentChip, AttachmentChipList } from '../AttachmentChip';
import { SessionTimeout } from '../SessionTimeout';
import { Section } from './Section';

const noop = () => {};

// `contain: paint` makes the frame the containing block of a fixed overlay, so the banner and the dim stay inside it.
function Stage({ height, children }: { height: number; children: ReactNode }) {
  const style: CSSProperties = { position: 'relative', contain: 'paint', height, flex: '1 1 26rem' };
  return <div className="gallery-frame" style={style}>{children}</div>;
}

// A thumbnail drawn in place of a picture file — tokens only, so the specimen carries no colour of its own.
const THUMB = `data:image/svg+xml,${encodeURIComponent(
  '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 56 56"><rect width="56" height="56" fill="currentColor" opacity="0.15"/>'
  + '<path d="M8 44 22 28l10 10 6-6 10 12z" fill="currentColor" opacity="0.4"/></svg>',
)}`;

const SINGLE: AskQuestionItem[] = [{
  header: 'Period', question: 'Which period should Sales by month cover?',
  options: [{ label: 'This year', description: 'January to now' }, { label: 'Last 12 months' }],
}];
const PREVIEW: AskQuestionItem[] = [{
  header: 'Send', question: 'Send this mail?',
  options: [
    { label: 'Send', description: 'To team@example.com', preview: 'Subject: Monthly report\n\nHello,\n\nThe report for March is ready.\n  - Sales by region\n  - Open items\n\nBest regards,\nuser1' },
    { label: 'Do not send' },
  ],
}];
const DANGER: AskQuestionItem[] = [{
  header: 'Apply', question: 'Apply the change to the Semantic Layer?',
  options: [{ label: 'Apply', description: 'The old join is removed', danger: true }, { label: 'Keep as a draft' }],
}];
const SEVERAL: AskQuestionItem[] = [
  { header: 'Region', question: 'Which region?', options: [{ label: 'East' }, { label: 'West' }] },
  { header: 'Metric', question: 'Which metrics?', multiSelect: true, options: [{ label: 'Sales' }, { label: 'Cost' }, { label: 'Margin' }] },
  { header: 'Name', question: 'What should the chart be called?' },
];

export function SharedParts() {
  return (
    <>
      <Section name="attachment-chip">
        <AttachmentChipList>
          <AttachmentChip kind="image" name="chart.png" size={48_200} thumbUrl={THUMB} onRemove={noop} />
          <AttachmentChip kind="image" name="upload.png" size={1_200_000} thumbUrl={THUMB} uploading onRemove={noop} />
          <AttachmentChip name="sales_by_month.csv" size={18_400} onRemove={noop} />
          <AttachmentChip name="query.sql" size={640} uploading onRemove={noop} />
          <AttachmentChip name="notes" size={2_300} onRemove={noop} />
          <AttachmentChip name="report.docx" size={38_600} onOpen={noop} onRemove={noop} />
          <AttachmentChip name="Pasted text 1" badge="TEXT" sub="SELECT region, SUM(amount) FROM sales" title="Expand" onOpen={noop} />
        </AttachmentChipList>
        <AttachmentChipList sent>
          <AttachmentChip kind="image" large name="photo.png" size={48_200} thumbUrl={THUMB} onOpen={noop} onRemove={noop} />
          <AttachmentChip kind="image" large name="loading.png" size={48_200} />
          <AttachmentChip name="Acme_report.xlsx" size={3_400_000} />
          <AttachmentChip name="sales_by_month.csv" size={18_400} href="#" />
        </AttachmentChipList>
        <div className="attachment-drop" style={{ position: 'relative', height: '8rem' }}><span><b>Drop here to attach</b></span></div>
      </Section>

      <Section name="ask-question">
        <div className="gallery-row" style={{ alignItems: 'flex-start' }}>
          <div style={{ flex: '1 1 22rem' }}><AskQuestion questions={SINGLE} onAnswer={() => false} /></div>
          <div style={{ flex: '1 1 22rem' }}><AskQuestion questions={DANGER} onAnswer={() => false} /></div>
        </div>
        <AskQuestion questions={PREVIEW} onAnswer={() => false} />
        <AskQuestion questions={SEVERAL} onAnswer={() => false} />
        <AskQuestion questions={SINGLE} onAnswer={noop} locked />
      </Section>

      <Section name="announcement-banner">
        <div className="gallery-row">
          <Stage height={90}>
            <AnnouncementBanner message="QUVI will be updated tonight at 22:00 for about 10 minutes." onDismiss={noop} />
          </Stage>
          <Stage height={90}>
            <AnnouncementBanner level="warning" message={'Maintenance in progress.\nAnswers may be slow until 18:00.'} onDismiss={noop} />
          </Stage>
        </div>
      </Section>

      <Section name="session-timeout">
        <Stage height={440}>
          <SessionTimeout inline state="warn" secondsLeft={272} idleSeconds={1500}
            onExtend={noop} onSignOut={noop} onDismiss={noop} onSignInAgain={noop} />
        </Stage>
        <div className="gallery-row">
          <Stage height={300}>
            <SessionTimeout inline state="expired" secondsLeft={0} idleSeconds={1500}
              onExtend={noop} onSignOut={noop} onDismiss={noop} onSignInAgain={noop} />
          </Stage>
          <Stage height={300}>
            <SessionTimeout inline state="expired" elsewhere secondsLeft={0} idleSeconds={1500}
              onExtend={noop} onSignOut={noop} onDismiss={noop} onSignInAgain={noop} />
          </Stage>
        </div>
      </Section>
    </>
  );
}
