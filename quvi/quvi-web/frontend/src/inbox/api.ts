import { callDataTool, neverApprove, ToolFailed } from '../host/appData';
import { askToCall } from '../host/askToCall';
import type { AskPerson } from '../host/tools';
import { t } from '../i18n';
import type { Stamp } from '../time';

/**
 * The calls behind the Inbox's Question screens — quvi-data's screen tools, called through the app tool door as the app
 * `inbox`. A read asks nobody. A write's first call comes back as quvi's own question to the person (the click is not the
 * approval), which the kernel puts in its confirm dialog; a person who rejects it writes nothing, and that is an answer here —
 * `null` — not a failure.
 */
const APP = 'inbox';

export { ToolFailed };

export interface QuestionOption {
  label: string;
  description?: string | null;
}
export interface QuestionEvidence {
  sql?: string | null;
  columns?: string[] | null;
  rows?: unknown[][] | null;
  note?: string | null;
  verdict?: string | null;
}
export interface QuestionAnswer {
  labels?: string[] | null;
  text?: string | null;
  answeredBy?: string | null;
  answeredAt?: Stamp;
  branchVersionId?: number | null;
  workflowId?: string | null;
}
export interface Question {
  source?: string | null;
  runId?: string | null;
  target?: string | null;
  header?: string | null;
  question: string;
  options?: QuestionOption[] | null;
  multiSelect?: boolean | null;
  evidence?: QuestionEvidence | null;
  answer?: QuestionAnswer | null;
}
export interface IssueLink {
  id: number;
  type: string;
  refId: string;
  label?: string | null;
}
export interface IssueEvent {
  id: number;
  type: string;
  actorId?: string | null;
  actorName?: string | null;
  viaAgent?: boolean | null;
  detail?: string | null;
  detailName?: string | null;
  body?: string | null;
  createdAt?: Stamp;
}
export interface Issue {
  id: number;
  universeId?: number | null;
  title: string;
  kind: string;
  state: 'OPEN' | 'CLOSED' | string;
  closeReason?: 'COMPLETED' | 'NOT_PLANNED' | string | null;
  assigneeId?: string | null;
  assigneeName?: string | null;
  dueDate?: string | null;
  createdBy?: string | null;
  createdByName?: string | null;
  createdAt?: Stamp;
  updatedAt?: Stamp;
  closedAt?: Stamp;
  links?: IssueLink[] | null;
  body?: string | null;
  events?: IssueEvent[] | null;
  question?: Question | null;
}

export interface AnswerBranch {
  versionId: number;
  name: string;
  createdBy?: string | null;
  createdByName?: string | null;
  mine?: boolean;
}
export interface Assignee {
  userId: string;
  name?: string | null;
}

/** quvi-data's cap on one page, and the batch web_quvi's queue loads. */
export const ANSWER_BATCH = 50;

const read = <T>(name: string, args: Record<string, unknown> = {}) => callDataTool<T>(APP, name, args, neverApprove);

/**
 * A write. `null` is "the person rejected it, or its time passed, which the dialog said — nothing was written"; every other refusal throws `ToolFailed` with quvi's sentence.
 * The kernel's dialog carries quvi's own lines, so the person reads what will be written before the write is allowed to run.
 */
async function write<T>(name: string, args: Record<string, unknown>): Promise<T | null> {
  let rejected = false;
  const ask: AskPerson = async (summary, asker, expiresIn) => {
    const approved = await askToCall({
      title: t('confirm.title'),
      confirmLabel: t('confirm.approve'),
      cancelLabel: t('confirm.reject'),
    })(summary, asker, expiresIn);
    if (!approved) rejected = true;
    return approved;
  };
  try {
    return await callDataTool<T>(APP, name, args, ask);
  } catch (e) {
    // The door answers a rejection with an error result; that is the person's own decision, not a refusal to report.
    if (rejected) return null;
    throw e;
  }
}

export interface OpenQuestions {
  issues: Issue[];
  total: number;
  canAnswer: boolean;
}

export async function listOpenQuestions(page = 0, size = ANSWER_BATCH): Promise<OpenQuestions> {
  const body = await read<{ content?: Issue[]; totalElements?: number; canAnswer?: boolean }>('ListOpenQuestions', { page, size });
  const issues = body.content ?? [];
  return { issues, total: Number(body.totalElements) || issues.length, canAnswer: body.canAnswer === true };
}

export async function getIssue(id: number): Promise<{ issue: Issue; canAnswer: boolean }> {
  const body = await read<{ issue: Issue; canAnswer?: boolean }>('GetIssue', { id });
  return { issue: body.issue, canAnswer: body.canAnswer === true };
}

export async function listAnswerBranches(): Promise<AnswerBranch[]> {
  return (await read<{ branches?: AnswerBranch[] }>('ListAnswerBranches')).branches ?? [];
}

export async function listIssueAssignees(issueId: number): Promise<Assignee[]> {
  return (await read<{ assignees?: Assignee[] }>('ListIssueAssignees', { issueId })).assignees ?? [];
}

export interface AnswerBody {
  labels: string[];
  text: string;
  /** '' is "my answer Branch" — quvi-data picks or opens it. */
  branch: string;
}

/** false when the person rejected the write. */
export async function answerQuestion(id: number, body: AnswerBody): Promise<boolean> {
  const args: Record<string, unknown> = { id, labels: body.labels };
  if (body.text !== '') args.text = body.text;
  if (body.branch !== '') args.branchVersionId = Number(body.branch);
  return (await write<{ answered?: boolean }>('AnswerQuestion', args)) !== null;
}

/** null when the person rejected the write; `noteFailed` is quvi's sentence when only the remark could not be left. */
export async function forwardQuestion(id: number, assigneeId: string, note: string): Promise<{ noteFailed?: string } | null> {
  const args: Record<string, unknown> = { id, assigneeId };
  if (note !== '') args.note = note;
  return write<{ noteFailed?: string }>('ForwardQuestion', args);
}

/** false when the person rejected the write. */
export async function closeWrongQuestion(id: number, reason: string): Promise<boolean> {
  return (await write<{ closed?: boolean }>('CloseWrongQuestion', { id, reason })) !== null;
}

/** The sentence a failed call is shown as — quvi-data's own when it wrote one. */
export function sentenceOf(e: unknown, fallback: string): string {
  return e instanceof ToolFailed && e.said !== '' ? e.said : fallback;
}

/** A tool this deployment does not have or has switched off (the door's 404, or the server's tool-absent text) — not a refusal of this call. */
export function isAbsent(e: unknown): boolean {
  if (!(e instanceof ToolFailed)) return false;
  return e.said === '' ? e.message === 'appTool.notFound' : /unknown tool|no such tool|\bno tool\b|tool\b.*(not found|not available|unavailable)/i.test(e.said);
}
