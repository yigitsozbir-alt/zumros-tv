#!/usr/bin/env bash
# Makes the stand-in's certificates in <dir>: a CA made for the run (ca.pem), the server's
# certificate for GitHub's host names signed by it (server-chain.pem, server.key), and the
# name Android looks the CA up by (ca.hash, its subject_hash_old). The CA's key is deleted
# once it has signed, so nothing else can ever be signed with it.
#
#   tools/ota-check/make-certs.sh <dir>
set -euo pipefail
dir=$1
mkdir -p "$dir"
cd "$dir"
umask 077

cat >ca.cnf <<'EOF'
[ req ]
distinguished_name = dn
prompt = no
x509_extensions = ca_ext
[ dn ]
CN = ZUMROS TV OTA check CA (made for one run and thrown away)
[ ca_ext ]
basicConstraints = critical, CA:TRUE
keyUsage = critical, keyCertSign, cRLSign
subjectKeyIdentifier = hash
EOF
openssl req -x509 -config ca.cnf -newkey rsa:2048 -nodes -keyout ca.key -out ca.pem -days 30 2>/dev/null

cat >server.ext <<'EOF'
basicConstraints = critical, CA:FALSE
keyUsage = critical, digitalSignature, keyEncipherment
extendedKeyUsage = serverAuth
subjectKeyIdentifier = hash
authorityKeyIdentifier = keyid
subjectAltName = DNS:api.github.com, DNS:github.com, DNS:release-assets.githubusercontent.com, DNS:objects.githubusercontent.com
EOF
openssl req -new -newkey rsa:2048 -nodes -keyout server.key -out server.csr -subj "/CN=api.github.com" 2>/dev/null
openssl x509 -req -in server.csr -CA ca.pem -CAkey ca.key -CAcreateserial -out server.pem -days 30 -extfile server.ext 2>/dev/null
cat server.pem ca.pem >server-chain.pem
openssl x509 -in ca.pem -noout -subject_hash_old >ca.hash
rm -f ca.key ca.srl server.csr ca.cnf server.ext
chmod 644 ca.pem ca.hash server-chain.pem server.pem
openssl verify -CAfile ca.pem server.pem
