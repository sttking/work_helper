# venyr6. Vertex AI may authenticate with the server's own account (ADC) — Decision Record

> Date: 2026-12-10
> Decision: an LLM key-file entry for vertex or gemini may say `"type": "adc"` with a `project`; quvi then issues the Vertex AI token from the server's own account (Application Default Credentials) instead of a Service Account key file. It is a form of the provider entry, like an API key or a key file; an entry that does not say it behaves as before.
> Rejected: a deployment switch (an env var, off by default, as BigQuery's DB Source ADC) — the entry already chooses how a provider authenticates, so a second knob only adds a way for the two to disagree; discovering the project from the metadata server — the URL would depend on where quvi runs; falling back to ADC when the key file is missing — it silently picks up whatever account the host has.
> 영향 도메인: llm_provider

## 1. Context

LLM-A3 said vertex authenticates only with a Service Account JSON key file, wherever it is deployed, and never
with ADC, the GCE metadata server, Workload Identity or the gcloud CLI, even inside GCP. The reason was that quvi
mostly runs on customer on-prem servers, where the default paths do not exist and only a key file behaves the same
everywhere. The rule carried its own pitfall: "a GCP deployment, so switch to ADC" breaks on-prem.

A customer deployment on GCP then changed its security governance so that no key file may sit on a server. Its
infrastructure team attaches a service account to the VM and asks that Vertex AI be called with that account
(issue #9839). Under LLM-A3 that deployment could not use Vertex AI at all.

## 2. Decision

ADC became a third form of the Google Cloud credential in a provider entry, beside the key file (and, for gemini,
the API key). `"type": "adc"` with `"project"` makes quvi take the server's own account through Google's default
credential lookup and carry the resulting access token as Bearer, exactly as with a key file. The project is
stated in the entry. The same form applies to vertex and to gemini's Vertex AI path (model call and Gemini web
search).

## 3. Why

The original reason for LLM-A3 still holds for on-prem: there, ADC finds nothing. What it forbade was making ADC the
default or a fallback, and that stays forbidden — only an entry that names `adc` uses it, so every existing
deployment is unaffected. Seen from quvi, ADC is one more way to issue the same one-hour token; Vertex sees no
difference on the wire. A credential choice already lives in the provider entry (API key, key file, Entra ID,
SigV4), so ADC went there too rather than behind a deployment-wide env var.

## 4. Consequences

- **`llm_provider.md`** — LLM-A3 now chooses the token source per entry: `adc` with `project` → the server's account,
  `json_key_file` → the key file, otherwise no credentials. LLM-I9 row 1 names the Google Cloud access token rather
  than the Service Account token.

## Appendix

### Changelog
- **2026-12-10** — Written.
