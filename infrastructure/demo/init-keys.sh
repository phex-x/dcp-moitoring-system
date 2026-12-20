#!/bin/sh
set -eu
umask 077
private=/keys/private/auth-jwt-private.pem
public=/keys/public/auth-jwt-public.pem
if [ ! -s "$private" ]; then
    if [ -e "$public" ]; then
        echo "JWT private key missing: cannot reuse existing public key" >&2
        exit 1
    fi
    openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$private.tmp"
    mv "$private.tmp" "$private"
fi
openssl pkey -in "$private" -pubout -out "$public.tmp"
if [ -e "$public" ] && ! cmp -s "$public" "$public.tmp"; then
    echo "JWT public and private keys do not match" >&2
    exit 1
fi
mv "$public.tmp" "$public"
chown 10001:10001 "$private"
chmod 600 "$private"
chmod 644 "$public"
chmod 755 /keys/private /keys/public
