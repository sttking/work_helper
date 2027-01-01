Made once with control-plane's `quvi_sign.py` license functions (control-plane#1020) and a throwaway ML-DSA-65 key
whose public half is `test-mldsa65.pub`; the private half was discarded. They pin the issuer's encoding — base64url
without padding, compact UTF-8 JSON, the `quvi-license:v1:` prefix — so do not regenerate them by Java code.
