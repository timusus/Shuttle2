# shellcheck shell=bash
# has_roborazzi DIR: true when the module in DIR applies the Roborazzi plugin.
has_roborazzi() {
  grep -Eq 'libs\.plugins\.roborazzi|io\.github\.takahirom\.roborazzi' "$1"/build.gradle* 2>/dev/null
}
