#!/usr/bin/env bash
# Push a diagnosis folder to its own orphan branch so it can be read back with git.
# Pushes made with the workflow token never start other workflows.
set -euo pipefail
dir=${1:?evidence folder}
branch=${2:?branch name}
if [[ ! -d "$dir" ]] || [[ -z "$(ls -A "$dir")" ]]; then
  echo "No evidence in $dir"
  exit 0
fi
cd "$dir"
rm -rf .git
git init -q
git checkout -q -b "$branch"
git add -A
git -c user.name="hione-diagnosis" -c user.email="41898282+github-actions[bot]@users.noreply.github.com" \
  commit -qm "Diagnosis evidence from run ${GITHUB_RUN_ID:-local}"
git push -q -f "https://x-access-token:${GH_TOKEN:?token}@github.com/${GITHUB_REPOSITORY:?repository}.git" "HEAD:refs/heads/$branch"
echo "Evidence pushed to $branch"
