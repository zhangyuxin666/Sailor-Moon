#!/bin/sh
set -eu
umask 077
dst=/archive/$2
# 【归档防覆盖】仅允许内容相同的日志段重复归档，临时文件与目标放在同一卷。（演练确认归档后：时间点恢复）
if test -e "$dst"; then cmp "$1" "$dst"; exit; fi
tmp=$(mktemp /archive/.part.XXXXXX)
trap 'rm -f "$tmp"' EXIT
cp "$1" "$tmp"
sync "$tmp"
ln "$tmp" "$dst"
sync -f /archive
