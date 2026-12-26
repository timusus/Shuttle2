# shellcheck shell=bash
# The seed scripts' onboarding skip. Sourced, not run; the caller defines radb().

# skip_onboarding <media_providers>: writes the debug app's prefs so it opens straight to the library, then launches it.
skip_onboarding() {
    local app_id="com.simplecityapps.shuttle.dev"
    # Granted up front: the import reads MediaStore, and the welcome that would ask is skipped.
    radb shell pm grant "$app_id" android.permission.READ_MEDIA_AUDIO >/dev/null 2>&1 || true
    radb shell "run-as ${app_id} mkdir -p shared_prefs" \
        || { echo "skip-onboarding: run-as failed -- is the debug APK installed?" >&2; exit 1; }
    radb shell "run-as ${app_id} sh -c 'cat > shared_prefs/${app_id}_preferences.xml'" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="media_providers">$1</string>
    <boolean name="changelog_show_on_launch" value="false" />
    <!-- An earlier launch, so InstallDefaults doesn't queue the first-run welcome (#1040); its analytics notice too -->
    <int name="previous_version_code" value="1" />
    <boolean name="pref_analytics_notice_shown" value="true" />
</map>
EOF
    echo "skip-onboarding: launching the app ..."
    radb shell am start -n "${app_id}/com.simplecityapps.shuttle.ui.MainActivity" >/dev/null
    sleep 3
}
