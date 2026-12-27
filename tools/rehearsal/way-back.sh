#!/usr/bin/env bash
# Puts an older version of the server and the panel back into this checkout, ready to deploy on
# the present database (docs/deployment.md, "Going back"). Commits nothing.
#
#   tools/rehearsal/way-back.sh <commit>
#
# Kept from the present version: the migrations, because the database has them, wrangler.toml
# and the deploy script, which copies the database first. Added: an empty class for every
# Durable Object that is deployed; Cloudflare refuses a version that lacks one.
set -euo pipefail

version=${1:?usage: $0 <commit>}
cd "$(git rev-parse --show-toplevel)"
if [ -n "$(git status --porcelain --untracked-files=no)" ]; then
  echo "This checkout has changes that are not committed; stopping." >&2
  exit 1
fi
git cat-file -e "$version^{commit}"

git rm -rq --ignore-unmatch -- server/src server/test admin
git checkout -q "$version" -- server/src server/test admin

# The older code keeps its own limit of accounts, which its tests state.
limit=$(git show "$version:server/wrangler.toml" | sed -n 's/^MAX_USERS = \(".*"\)$/\1/p')
sed -i.old "s/^MAX_USERS = .*/MAX_USERS = $limit/" server/wrangler.toml
rm server/wrangler.toml.old

classes=$(sed -n 's/^new_sqlite_classes = \[\(.*\)\]$/\1/p' server/wrangler.toml | tr -d '" ' | tr ',' '\n')
kept=()
for class in $classes; do
  grep -Eq "export .*\b$class\b" server/src/index.ts || kept+=("$class")
done
if [ ${#kept[@]} -gt 0 ]; then
  {
    echo 'import { DurableObject } from "cloudflare:workers";'
    echo
    echo '// Deployed by a later version: Cloudflare refuses a deploy without them. Nothing opens one here.'
    for class in "${kept[@]}"; do echo "export class $class extends DurableObject {}"; done
  } > server/src/kept-objects.ts
  printf '\nexport { %s } from "./kept-objects";\n' "$(IFS=,; echo "${kept[*]}" | sed 's/,/, /g')" >> server/src/index.ts
fi
git add -A server/src server/test server/wrangler.toml admin
echo "server/ and admin/ are those of $(git rev-parse --short "$version")${kept[*]:+, with an empty ${kept[*]}}."
