#!/bin/sh
set -eu
umask 077
dst=/archive/$2
# 相同内容的归档重试可以成功，不同内容绝不覆盖。临时文件与目标在同一卷。
if test -e "$dst"; then cmp "$1" "$dst"; exit; fi
tmp=$(mktemp /archive/.part.XXXXXX)
trap 'rm -f "$tmp"' EXIT
cp "$1" "$tmp"
sync "$tmp"
ln "$tmp" "$dst"
sync -f /archive
