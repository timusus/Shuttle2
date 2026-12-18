# shellcheck shell=bash
# Sourced by release-smoke.sh and e2e-release.sh.
#
# crash_in <package> <threadtime-logcat-file>: prints each crash or ANR of the app and succeeds when there
# is one. A line logged with the tag `e2e-phase` names the phase the reports after it belong to.
crash_in() {
    awk -v app="$1" '
        BEGIN { gsub(/\./, "\\.", app); proc = app "(:[A-Za-z0-9_.]+)?" }
        $6 ~ /^e2e-phase:?$/ { phase = $NF }
        # A Java crash names its process on the line after FATAL EXCEPTION.
        /AndroidRuntime.*FATAL EXCEPTION/ { header = $0; next }
        header != "" && /AndroidRuntime.*Process: / {
            if ($0 ~ ("Process: " proc ", PID")) { during(); print header; report(40) }
            header = ""
        }
        $0 ~ ("ANR in " proc "($|[ (])") { during(); report(15) }
        $0 ~ (">>> " proc " <<<") { during(); report(40) }
        # Other processes interleave: print only the reporting line pid and tag (threadtime fields 3 and 6).
        left > 0 && $3 == pid && $6 == tag { print; left-- }
        function during() { if (phase != "") print "---- during phase " phase " ----" }
        function report(lines) { pid = $3; tag = $6; left = lines; found = 1 }
        END { exit !found }
    ' "$2"
}
