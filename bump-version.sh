#!/usr/bin/env bash
#
# Cuts a release locally, the way AGENTS.md describes it ("Before Every Commit"):
#
#   1. refuses unless the working tree is clean and `## [Unreleased]` has entries
#   2. turns `## [Unreleased]` into an empty `## [Unreleased]` above `## [x.y.z] - <date>`
#   3. sets `pluginVersion` in gradle.properties
#   4. runs the release gate: ./gradlew test buildPlugin verifyPlugin
#   5. commits both files as `Release x.y.z` and creates the annotated tag `vx.y.z`
#
# It never pushes and never publishes: it ends by printing the commands that do.
# If anything fails before the commit, CHANGELOG.md and gradle.properties are put back.

set -euo pipefail

cd "$(dirname "$0")"

fail() {
  echo "bump-version: $*" >&2
  exit 1
}

NEW_VERSION="${1:-}"
if [[ -z "$NEW_VERSION" ]]; then
  echo "Usage: ./bump-version.sh <new-version>" >&2
  echo "Example: ./bump-version.sh 1.6.0" >&2
  exit 1
fi
[[ "$NEW_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "'$NEW_VERSION' is not a version like 1.6.0"

CURRENT_VERSION=$(sed -n 's/^pluginVersion[[:space:]]*=[[:space:]]*//p' gradle.properties)
[[ "$CURRENT_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "cannot read pluginVersion from gradle.properties"

TAG="v$NEW_VERSION"
TODAY=$(date +%Y-%m-%d)
ZIP="build/distributions/sql-migration-visualizer-$NEW_VERSION.zip"

is_newer() {
  local new current i
  IFS=. read -r -a new <<<"$1"
  IFS=. read -r -a current <<<"$2"
  for i in 0 1 2; do
    if ((10#${new[i]} > 10#${current[i]})); then return 0; fi
    if ((10#${new[i]} < 10#${current[i]})); then return 1; fi
  done
  return 1
}

is_newer "$NEW_VERSION" "$CURRENT_VERSION" || fail "$NEW_VERSION is not newer than the current $CURRENT_VERSION"

if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
  fail "tag $TAG already exists"
fi
[[ -z "$(git status --porcelain)" ]] || fail "the working tree is not clean; commit or stash first"

grep -q '^## \[Unreleased\]' CHANGELOG.md || fail "CHANGELOG.md has no '## [Unreleased]' heading"
if grep -q "^## \[$NEW_VERSION\]" CHANGELOG.md; then
  fail "CHANGELOG.md already has a section for $NEW_VERSION"
fi

UNRELEASED=$(awk '/^## \[Unreleased\]/ { inside = 1; next } /^## \[/ { inside = 0 } inside' CHANGELOG.md)
if ! grep -q '^[[:space:]]*[-*] ' <<<"$UNRELEASED"; then
  fail "'## [Unreleased]' has no entries; there is nothing to release"
fi

echo "Releasing $CURRENT_VERSION → $NEW_VERSION"

COMMITTED=0
restore_on_failure() {
  if [[ "$COMMITTED" -eq 0 ]]; then
    rm -f CHANGELOG.md.tmp gradle.properties.tmp
    git checkout HEAD -- CHANGELOG.md gradle.properties
    echo "bump-version: stopped before the commit; CHANGELOG.md and gradle.properties are as they were" >&2
  fi
}
trap restore_on_failure EXIT

awk -v heading="## [$NEW_VERSION] - $TODAY" '
  !done && /^## \[Unreleased\]/ { print; print ""; print heading; done = 1; next }
  { print }
' CHANGELOG.md > CHANGELOG.md.tmp
mv CHANGELOG.md.tmp CHANGELOG.md

awk -v version="$NEW_VERSION" '
  /^pluginVersion[[:space:]]*=/ { print "pluginVersion = " version; next }
  { print }
' gradle.properties > gradle.properties.tmp
mv gradle.properties.tmp gradle.properties

grep -q "^## \[$NEW_VERSION\] - $TODAY\$" CHANGELOG.md || fail "could not write the $NEW_VERSION heading to CHANGELOG.md"
grep -q "^pluginVersion = $NEW_VERSION\$" gradle.properties || fail "could not set pluginVersion in gradle.properties"

./gradlew test buildPlugin verifyPlugin

[[ -f "$ZIP" ]] || fail "buildPlugin did not produce $ZIP"

CHANGED=$(git status --porcelain | sed 's/^...//' | sort | tr '\n' ' ')
[[ "$CHANGED" == "CHANGELOG.md gradle.properties " ]] || fail "unexpected changes after the build: $CHANGED"

git add CHANGELOG.md gradle.properties
git commit -m "Release $NEW_VERSION"
COMMITTED=1
git tag -a "$TAG" -m "$TAG"

BRANCH=$(git rev-parse --abbrev-ref HEAD)

cat <<EOF

Release $NEW_VERSION is committed and tagged $TAG locally. Nothing was pushed.
The plugin ZIP is $ZIP

To publish it, write the release notes and run:

  git push origin $BRANCH
  git push origin $TAG
  gh release create $TAG $ZIP --title "$TAG" --notes-file <release-notes.md>

To undo it instead:

  git tag -d $TAG && git reset --hard HEAD~1
EOF
