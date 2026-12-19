#!/bin/sh
# Builds a Release archive and uploads it to App Store Connect, for TestFlight and the App Store: the
# same build goes to both. It signs and uploads as the Apple account in Xcode › Settings › Accounts,
# or, when these are set, as an App Store Connect API key (Users and Access › Integrations, role App
# Manager or Admin):
#   FOTELA_ASC_KEY_ID, FOTELA_ASC_ISSUER   the key's id and its issuer
#   FOTELA_ASC_KEY                         its .p8; default ~/.private_keys/AuthKey_<id>.p8
#   FOTELA_BUILD                           the build number; default the UTC time, which only grows
# The app record (bundle id app.fotela.ios) must exist in App Store Connect first. Signing is
# automatic: xcodebuild makes the distribution certificate and the profiles.
# Pass --no-upload to stop after exporting the .ipa into build/export.
set -eu
cd "$(dirname "$0")"

upload=yes
[ "${1:-}" = --no-upload ] && upload=no

auth=-allowProvisioningUpdates
if [ -n "${FOTELA_ASC_KEY_ID:-}" ]; then
	: "${FOTELA_ASC_ISSUER:?set FOTELA_ASC_ISSUER with FOTELA_ASC_KEY_ID}"
	key=${FOTELA_ASC_KEY:-$HOME/.private_keys/AuthKey_$FOTELA_ASC_KEY_ID.p8}
	[ -f "$key" ] || { echo "no API key at $key" >&2; exit 2; }
	auth="$auth -authenticationKeyPath $key -authenticationKeyID $FOTELA_ASC_KEY_ID -authenticationKeyIssuerID $FOTELA_ASC_ISSUER"
fi
team=$(sed -n 's/^DEVELOPMENT_TEAM *= *//p' Local.xcconfig)
[ -n "$team" ] || { echo "DEVELOPMENT_TEAM is empty in Local.xcconfig" >&2; exit 2; }
build=${FOTELA_BUILD:-$(date -u +%Y%m%d%H%M)}

# The licence asks that the source of what is shipped can be had: a build must be of a commit.
if [ "$upload" = yes ] && [ -n "$(git status --porcelain --untracked-files=no)" ]; then
	echo "uncommitted changes: commit them first, so that the build has its source" >&2
	exit 2
fi
commit=$(git rev-parse --short HEAD)

out=build
rm -rf "$out"
mkdir -p "$out"

./build-core.sh
xcodegen generate

# shellcheck disable=SC2086
xcodebuild -project FotelaBackup.xcodeproj -scheme FotelaBackup -configuration Release \
	-destination 'generic/platform=iOS' -archivePath "$out/fotela.xcarchive" \
	CURRENT_PROJECT_VERSION="$build" $auth archive

plutil -replace teamID -string "$team" -o "$out/ExportOptions.plist" ExportOptions.plist
[ "$upload" = no ] && plutil -replace destination -string export "$out/ExportOptions.plist"

# The export calls rsync with flags only Apple's own accepts, and Apple's starts its other end by
# name from PATH: any other rsync on PATH (Homebrew's) fails it with "Copy failed". So the export
# sees the system's folders only.
# shellcheck disable=SC2086
PATH=/usr/bin:/bin:/usr/sbin:/sbin xcodebuild -exportArchive -archivePath "$out/fotela.xcarchive" \
	-exportOptionsPlist "$out/ExportOptions.plist" -exportPath "$out/export" $auth

if [ "$upload" = yes ]; then
	echo "uploaded build $build of $commit; it appears in TestFlight once App Store Connect has processed it"
else
	echo "exported build $build of $commit to $out/export"
fi
