// The issuer refused or failed — words for the person (ADR d0aw9x). Its own module so that core/issuer.ts and
// core/stepUp.ts, which use each other, both take it without a cycle at load time.
export class IssueFailed extends Error {}
