#!/usr/bin/env bash
# Does pull request $PR of $REPO name an open issue assigned to its author? With DRY_RUN=1 it only prints the answer.
set -euo pipefail

LABEL="needs issue"
MARK="<!-- issue-first -->"

pr=$(gh api "repos/$REPO/pulls/$PR")
author=$(jq -r .user.login <<<"$pr")
# What the author wrote, without the template's hidden notes.
text=$(jq -r '(.title + "\n" + (.body // "")) | gsub("(?s)<!--.*?-->"; "")' <<<"$pr")

ok=""
if grep -qiE '^[[:space:]]*[-*] \[x\] small bug fix' <<<"$text"; then ok="small bug fix"; fi

if [ -z "$ok" ]; then
  # "#12" or the full address of an issue here; at most ten are looked up.
  numbers=$( { grep -oE "(^|[^[:alnum:]_/&])#[0-9]{1,7}|github\.com/$REPO/issues/[0-9]{1,7}" <<<"$text" || true; } | grep -oE '[0-9]+$' | awk '!seen[$0]++' | head -n 10 || true)
  for n in $numbers; do
    found=$(gh api "repos/$REPO/issues/$n" 2>/dev/null) || continue
    if jq -e --arg a "$author" '(has("pull_request") | not) and .state == "open" and any(.assignees[]; .login == $a)' <<<"$found" >/dev/null; then ok="issue #$n"; break; fi
  done
fi

labelled=$(jq --arg l "$LABEL" 'any(.labels[]; .name == $l)' <<<"$pr")
echo "PR #$PR by $author: ${ok:-no open issue assigned to the author}"
if [ -n "${DRY_RUN:-}" ]; then exit 0; fi

if [ -n "$ok" ]; then
  if [ "$labelled" = true ]; then gh api -X DELETE "repos/$REPO/issues/$PR/labels/needs%20issue" >/dev/null; fi
  exit 0
fi

if [ "$labelled" = false ]; then gh api "repos/$REPO/issues/$PR/labels" -f "labels[]=$LABEL" >/dev/null; fi
said=$(gh api --paginate "repos/$REPO/issues/$PR/comments" --jq ".[] | select(.body | startswith(\"$MARK\")) | .id")
if [ -n "$said" ]; then exit 0; fi
gh api "repos/$REPO/issues/$PR/comments" -f body="$MARK
Thanks for the pull request, @$author! I couldn't find an open issue here that's assigned to you.

- **For a feature:** please open an issue, or comment on the existing one, and wait until it's assigned to you. Then add its number to the description, for example \`Closes #123\`.
- **For a small bug fix:** tick \"Small bug fix\" in the description. If the line isn't there, add \`- [x] Small bug fix\`.

The label goes away by itself when you next edit the description or push. Why we do this is in [CONTRIBUTING.md](https://github.com/$REPO/blob/main/CONTRIBUTING.md)." >/dev/null
