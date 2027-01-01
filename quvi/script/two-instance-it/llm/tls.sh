#!/bin/sh
# An authority and a certificate of the provider's hosts, for one run. tls.sh DIR
set -e; mkdir -p "$1"; cd "$1"
openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj "/CN=two-instance test" -keyout ca.key -out ca.pem 2>/dev/null
openssl req -newkey rsa:2048 -nodes -subj "/CN=api.anthropic.com" -keyout leaf.key -out leaf.csr 2>/dev/null
printf 'subjectAltName=DNS:api.anthropic.com,DNS:*.anthropic.com,DNS:*.openai.com,DNS:chatgpt.com,DNS:claude.ai,DNS:*.claude.ai,DNS:*.claude.com\nbasicConstraints=CA:FALSE\n' > ext
openssl x509 -req -in leaf.csr -CA ca.pem -CAkey ca.key -CAcreateserial -days 2 -extfile ext -out leaf.pem 2>/dev/null
rm -f ca.key leaf.csr ext ca.srl; chmod 644 ./*
