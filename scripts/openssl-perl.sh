#!/bin/sh
set -eu

# openssl-src 300.6.0 invokes Perl in a copy of OpenSSL's source tree.
perl=${AIRLYRICS_OPENSSL_PERL:?}
if [ "$perl" -ef "$0" ]; then
    echo "Recursive OpenSSL Perl configuration" >&2
    exit 1
fi
if [ "${TARGET-}" = aarch64-linux-android ] && [ "${1-}" = ./Configure ]; then
    for option do
        if [ "$option" = linux-aarch64 ]; then
            if [ "${CARGO_PKG_NAME-}:${CARGO_PKG_VERSION-}" != openssl-sys:0.9.118 ] ||
                ! grep -qx 'MAJOR=3' VERSION.dat ||
                ! grep -qx 'MINOR=6' VERSION.dat ||
                ! grep -qx 'PATCH=2' VERSION.dat; then
                echo "Review the Android OpenSSL options for this version" >&2
                exit 1
            fi
            set -- "$@" no-sm2-precomp
            break
        fi
    done
fi
exec "$perl" "$@"
