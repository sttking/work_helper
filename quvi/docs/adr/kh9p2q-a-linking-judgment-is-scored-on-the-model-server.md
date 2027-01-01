# kh9p2q. A Linking judgment is scored on the model server and answered in its reply — Decision Record

> Date: 2026-12-01
> Decision: a Linking node's Decision Head judgment is one request — the decoding processor applies the head at every
>   candidate's slot and spells the picks (Threshold sent with the request) in its reply. Hidden states are read back
>   only by a Training Run. A Universe's Linking judgments share one cache salt, whatever their conversation.
> Rejected: reading the slots' hidden states back from the capture route in service — the capture lives on the box
>   that served the request, so with several boxes behind a gateway the read finds nothing; pinning the read to that box
>   by a routing key — the gateway's pass-through route does not honour one; spelling every candidate's probability —
>   the reply would grow with the candidates, thousands of them; a cache salt per conversation — no two questions
>   shared the system prompt and the list.
> 영향 도메인: decision

## 1. Context

Schema Linking and Expression Linking judge every candidate of a question in one prompt, with one answer slot per
candidate (DN-I13). The model server computes logits for the last prompt token only, so the slots' hidden states were
asked for by position: the decoding processor wrote them to a file on the box, and quvi read them back with a second
request and applied the head itself. That path was built for collecting Training Run data and was then used in service.

It held while one box served each model. A gateway that spreads one model over several boxes sends the second request
to any of them; the gateway in use could pass the read-back route to one box only, so capture was switched on for a
single box and every other box could not serve a Linking head (quvllm-plugin#18). A model served by more than one box is
the ordinary case, not ours alone. The candidates of Schema Linking can also grow to thousands, which makes the rows
read back large and a reply that spells every candidate's probability long.

## 2. Decision

1. In service, a Linking judgment sends the head and the Threshold with the positions; the processor scores each slot
   as the prompt is computed and its reply spells the picked slots — at or above the Threshold, or the likeliest one —
   with their probabilities. The reply is the whole answer.
2. The capture route is a Training Run's only: training needs the hidden states themselves.
3. The salt of a Linking request is the Universe's, so judgments of other conversations and of none reuse the cached
   system prompt and list; the conversation's key still routes its requests.
4. The positions one request may list go from 1024 to 8192.

## 3. Why

A judgment that is one request with nothing left behind works with any number of boxes behind any gateway, which no
routing arrangement achieves for a two-request read. Sending the head with every request was already how a single
answer slot was scored (DN-C1), so the box holds no state to register either. The reply carries the picks rather than
every probability because its length is decoding time: thousands of candidates spelled one by one would cost more than
the forward pass they save. The trade-off accepted is that Expression Linking's record keeps the probabilities of the
picked Expressions only, and that more than 256 picks cannot be spelled — a judgment picking that many has already
overflowed the next step's prompt.

## 4. Consequences

- **`decision.md`** — DN-C5 splits service (scored on the server, picks in the reply, the Universe's salt) from a
  Training Run (capture and read back); DN-I14 and DN-I17 say one request returns the picks, and DN-I17 records the
  picked Expressions' probabilities; DN-I19's cache bullet names the Universe's salt for Linking nodes; DN-I1 row 6 no
  longer needs a capture directory to serve; DN-C3 row 3 refuses a Training Run on a model server that keeps no
  capture. The open question on several boxes is left for Training Runs only.

## Appendix

### Changelog
- **2026-12-01** — Written.
