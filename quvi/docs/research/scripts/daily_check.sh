#!/bin/bash
set -euo pipefail

# The deterministic half of the nightly run (docs/research/NIGHTLY_RUN.md). It runs no agent: discovery,
# the verdicts and the drafts are the run's own work, and this script does what must come out the
# same every night — the dedup/tombstone gate, the report's shape, the queue's metadata, the commits.
#
#   docs/research/scripts/daily_check.sh prepare   checks the checkout, takes the state branch from origin, prints the night's paths
#   docs/research/scripts/daily_check.sh gate      splits _raw/<DATE>.json into candidates and writes the gate's verdicts
#   docs/research/scripts/daily_check.sh report    assembles daily_check/<DATE>.md from the verdicts, publishes the state branch
#   docs/research/scripts/daily_check.sh publish   writes the queue metadata for the drafts, publishes the state branch
#
# Everything this script writes is under daily_check/, a worktree of the state branch research-daily-queue
# (scripts/pop_daily_queue.py). It writes nothing to main and pushes only that branch. DRY_RUN=1 makes
# report and publish print the push instead of making it.
#
# Every subcommand can be run again on the same day: what is on disk for the date is reused. It runs from any
# directory: it moves into the unit (docs/research/), and every path below is relative to it.

REPO_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DATE_TAG="$(TZ=Asia/Seoul date +%Y%m%d)"
DATE_DISPLAY="$(TZ=Asia/Seoul date +%Y-%m-%d)"

OUTPUT_DIR="daily_check"
RAW_DIR="${OUTPUT_DIR}/_raw"
CAND_DIR="${OUTPUT_DIR}/_candidates/${DATE_TAG}"
RAW_MD="${RAW_DIR}/${DATE_TAG}.md"
RAW_JSON="${RAW_DIR}/${DATE_TAG}.json"
FINAL_FILE="${OUTPUT_DIR}/${DATE_TAG}.md"
STAGE_DIR="${OUTPUT_DIR}/_staged/${DATE_TAG}"

# A tombstone that re-surfaces is listed in full only on its first sighting, or after a gap longer
# than this window; repeats within it collapse into a one-line count in the report.
RECENT_REAPPEAR_DAYS=7

cd "$REPO_DIR"

# Commit and push the state branch — the report, _raw/, _candidates/, the drafts and the sightings,
# all in the daily_check/ worktree. pop_daily_queue.py --push commits whatever changed there and
# retries a rejected push once after taking origin's. DRY_RUN=1 prints instead of publishing.
publish_state() {
    if [ "${DRY_RUN:-0}" = "1" ]; then
        echo "+ python3 scripts/pop_daily_queue.py --push   (dry run: state branch research-daily-queue)"
        return 0
    fi
    python3 scripts/pop_daily_queue.py --push
}

# ================================================================
# prepare — before discovery
# ================================================================
cmd_prepare() {
    for _cmd in git jq python3; do
        command -v "$_cmd" &>/dev/null || { echo "FATAL: $_cmd is not on PATH"; exit 1; }
    done
    if [ -z "$(git config user.name || true)" ] || [ -z "$(git config user.email || true)" ]; then
        echo "FATAL: git has no user.name / user.email here — the run commits the report and the queue to the state branch."
        echo "       Set them in this clone to the person the run acts as, then start again."
        exit 1
    fi

    # The gate reads the pending drafts and the judged records so that a candidate already waiting,
    # or judged with its PR not merged yet, is not drafted again — and they are in this checkout only
    # after the state branch is pulled. The pull also makes daily_check/ its worktree.
    python3 scripts/pop_daily_queue.py --pull \
        || echo "WARNING: could not take the state branch from origin — the dedup gate sees only this checkout's drafts and judgments."

    mkdir -p "$RAW_DIR" "$CAND_DIR"
    # Only today's _raw/_candidates are ever read again. The queue's --prune clears them once it
    # drains; this backstop covers weeks when it does not.
    find "$RAW_DIR" -maxdepth 1 -type f -mtime +7 -delete
    find "${OUTPUT_DIR}/_candidates" -mindepth 1 -maxdepth 1 -type d -mtime +7 -exec rm -rf {} +

    echo "date:        ${DATE_DISPLAY}"
    echo "discovery:   ${RAW_MD} (prose), ${RAW_JSON} (Recommend candidates)"
    [ -f "$RAW_JSON" ] && jq empty "$RAW_JSON" 2>/dev/null && echo "             ${RAW_JSON} already exists and is valid JSON."
    echo "candidates:  ${CAND_DIR}/"
    echo "drafts:      ${STAGE_DIR}/"
}

# ================================================================
# gate — after discovery
# ================================================================
cmd_gate() {
    if [ ! -f "$RAW_JSON" ] || ! jq empty "$RAW_JSON" 2>/dev/null; then
        echo "FATAL: no valid discovery output at ${RAW_JSON}"; exit 1
    fi
    mkdir -p "$CAND_DIR"

    jq -c '.candidates[]' "$RAW_JSON" | while IFS= read -r item; do
        seq=$(echo "$item" | jq -r '.seq')
        type=$(echo "$item" | jq -r '.type')
        printf -v padded "%03d" "$seq"
        echo "$item" > "${CAND_DIR}/${type}_${padded}.json"
    done

    PAPER_COUNT=$(find "$CAND_DIR" -maxdepth 1 -name 'paper_*.json' | wc -l)
    BLOG_COUNT=$(find "$CAND_DIR" -maxdepth 1 -name 'blog_*.json' | wc -l)
    echo "Extracted: $PAPER_COUNT papers, $BLOG_COUNT blogs"

    # Discovery's own dedup is a judgment and lets registered and removed material through. The
    # gate checks catalog (duplicate), removed.json (tombstone) and the pending queue (staged)
    # exactly, and writes those candidates' verdicts itself, so no judgment is spent on them.
    TODAY_YYMMDD="$(TZ=Asia/Seoul date +%y%m%d)"
    REAPPEAR_THRESHOLD="$(TZ=Asia/Seoul date -d "${RECENT_REAPPEAR_DAYS} days ago" +%y%m%d)"
    GATE_MAP=$(python3 scripts/build_catalog.py classify-batch "$CAND_DIR" --record-reappearance "$TODAY_YYMMDD" 2>/dev/null || echo '{}')
    GATE_DUP=0
    GATE_TOMB=0

    for candidate_file in "$CAND_DIR"/*.json; do
        [ -f "$candidate_file" ] || continue
        base=$(basename "$candidate_file")
        status=$(echo "$GATE_MAP" | jq -r --arg k "$base" '.[$k].status // "new"')
        [ "$status" = "new" ] && continue   # genuinely new → leave for curate

        verdict_file="${candidate_file%.json}.verdict"
        # A verdict already judged on an earlier pass of the same day is kept — once drafted, a
        # candidate reads as staged, and the gate must not overwrite its CORE/KEEP with DUPLICATE.
        [ -f "$verdict_file" ] && ! grep -q "^GATED:" "$verdict_file" && continue

        cand_category=$(jq -r '.category' "$candidate_file")
        match_id=$(echo "$GATE_MAP" | jq -r --arg k "$base" '.[$k].match_id // ""')

        if [ "$status" = "judged" ]; then
            outcome=$(echo "$GATE_MAP" | jq -r --arg k "$base" '.[$k].outcome // ""')
            branch=$(echo "$GATE_MAP" | jq -r --arg k "$base" '.[$k].branch // ""')
            judged_on=$(echo "$GATE_MAP" | jq -r --arg k "$base" '.[$k].date_judged // "?"')
            if [ "$outcome" = "rejected" ]; then
                gate_verdict="TOMBSTONED"
                gate_rationale="Rejected in the approval queue (${judged_on}, ${match_id}); its tombstone is in the PR from ${branch}: $(echo "$GATE_MAP" | jq -r --arg k "$base" '.[$k].reason // ""')"
                GATE_TOMB=$((GATE_TOMB + 1))
            else
                gate_verdict="DUPLICATE"
                gate_rationale="Approved in the approval queue (${judged_on}) as ${match_id}; registered in the PR from ${branch}, not yet in main"
                GATE_DUP=$((GATE_DUP + 1))
            fi
        elif [ "$status" = "duplicate" ] || [ "$status" = "staged" ]; then
            gate_verdict="DUPLICATE"
            if [ "$status" = "staged" ]; then
                gate_rationale="Already drafted and waiting in the approval queue as ${match_id} (deterministic dedup gate)"
            else
                gate_rationale="Already in catalog as ${match_id} (deterministic dedup gate)"
            fi
            GATE_DUP=$((GATE_DUP + 1))
        else  # tombstoned
            tomb_date=$(echo "$GATE_MAP" | jq -r --arg k "$base" '.[$k].date_removed // "?"')
            tomb_reason=$(echo "$GATE_MAP" | jq -r --arg k "$base" '.[$k].reason // ""')
            last_reappeared=$(echo "$GATE_MAP" | jq -r --arg k "$base" '.[$k].last_reappeared // ""')
            # Collapse only a genuine repeat: last seen in the window [threshold, today) — i.e. on a
            # strictly earlier run within the last RECENT_REAPPEAR_DAYS. First sighting, resurfaced
            # after a longer gap, or a same-day re-run (last_reappeared >= today) → surface in full for
            # a human reconsideration call. (The >= today guard makes same-day re-runs idempotent.)
            if [ -n "$last_reappeared" ] && [[ ! "$last_reappeared" < "$REAPPEAR_THRESHOLD" ]] && [[ "$last_reappeared" < "$TODAY_YYMMDD" ]]; then
                gate_verdict="TOMBSTONED_REPEAT"
            else
                gate_verdict="TOMBSTONED"
            fi
            gate_rationale="Previously removed (${tomb_date}, ${match_id}): ${tomb_reason}"
            GATE_TOMB=$((GATE_TOMB + 1))
        fi

        # GATED sentinel + structured verdict (report collects it as-is)
        {
            echo "GATED: true"
            echo "DIFFICULTY: —"
            echo "THEME: —"
            echo "RIGOR: —"
            echo "DEPTH: —"
            echo "NOVELTY: —"
            echo "VERDICT: ${gate_verdict}"
            echo "RATIONALE: ${gate_rationale}"
            echo "PROGRESSION: —"
            echo "CATEGORY: ${cand_category}"
            echo "RELOCATED_FROM:"
        } > "$verdict_file"
    done
    echo "Gate: ${GATE_DUP} duplicate + ${GATE_TOMB} tombstoned"
    echo "Candidates that need a verdict (${CAND_DIR}/<stem>.verdict):"
    local n=0
    for f in "$CAND_DIR"/*.json; do
        [ -f "$f" ] || continue
        [ -f "${f%.json}.verdict" ] && continue
        echo "  $(basename "$f" .json)"
        n=$((n + 1))
    done
    echo "${n} to judge."
}

# ================================================================
# report — after the verdicts
# ================================================================
cmd_report() {
    if [ ! -f "$RAW_JSON" ] || ! jq empty "$RAW_JSON" 2>/dev/null; then
        echo "FATAL: no valid discovery output at ${RAW_JSON}"; exit 1
    fi

    if [ "$(jq '.candidates | length' "$RAW_JSON")" -eq 0 ]; then
        {
            echo "# Daily Check — ${DATE_DISPLAY}"
            echo ""
            echo "No new candidates found."
            echo ""
            echo "## Scan Metadata"
            echo "- Timestamp: $(TZ=Asia/Seoul date '+%Y-%m-%d %H:%M:%S KST')"
        } > "$FINAL_FILE"
        publish_state
        echo "CORE/KEEP to draft: 0"
        return 0
    fi

    # Tallies the report's statistics read: what the gate cut, and how many new candidates carry
    # a structured verdict. A candidate with no verdict file is reported as CURATE_FAILED.
    GATE_DUP=0; GATE_TOMB=0; CURATE_TOTAL=0; CURATE_SUCCESS=0
    for f in "$CAND_DIR"/*.json; do
        [ -f "$f" ] || continue
        v="${f%.json}.verdict"
        if [ -f "$v" ] && grep -q "^GATED:" "$v"; then
            if grep -q "^VERDICT: DUPLICATE" "$v"; then GATE_DUP=$((GATE_DUP + 1)); else GATE_TOMB=$((GATE_TOMB + 1)); fi
            continue
        fi
        CURATE_TOTAL=$((CURATE_TOTAL + 1))
        [ -f "$v" ] && grep -q "^VERDICT:" "$v" && CURATE_SUCCESS=$((CURATE_SUCCESS + 1))
    done

    # ─── helper to extract fields from a verdict file ───
    # The curate agent may emit a free-reasoning preamble *before* the structured block, and that
    # preamble may incidentally contain a prose line starting with a field name like "FR:" (2026-06-15 #4 case:
    # the preamble's "FR: it directly informs Q33…" masked the real "FR: Y"). The structured block ends the
    # file, so take the last match (tail), not the first (head).
    extract_field() {
        local file="$1" field="$2"
        grep "^${field}:" "$file" 2>/dev/null | tail -1 | sed "s/^${field}: *//" || echo ""
    }

    # ─── collect all candidate + verdict data into a temporary TSV ───
    TRIAGE_TMP=$(mktemp)

    for candidate_file in "$CAND_DIR"/*.json; do
        [ -f "$candidate_file" ] || continue

        local_json=$(cat "$candidate_file")
        seq=$(echo "$local_json" | jq -r '.seq')
        type=$(echo "$local_json" | jq -r '.type')
        title=$(echo "$local_json" | jq -r '.title')
        category=$(echo "$local_json" | jq -r '.category')

        verdict_file="${candidate_file%.json}.verdict"

        if [ -f "$verdict_file" ] && ! grep -q "CURATE_FAILED" "$verdict_file"; then
            difficulty=$(extract_field "$verdict_file" "DIFFICULTY")
            theme=$(extract_field "$verdict_file" "THEME")
            novelty=$(extract_field "$verdict_file" "NOVELTY")
            fr=$(extract_field "$verdict_file" "FR")
            [ -z "$fr" ] && fr="—"
            summary_ko=$(extract_field "$verdict_file" "SUMMARY_KO")
            [ -z "$summary_ko" ] && summary_ko="—"
            rationale=$(extract_field "$verdict_file" "RATIONALE")
            progression=$(extract_field "$verdict_file" "PROGRESSION")
            [ -z "$progression" ] && progression="—"
            verdict=$(extract_field "$verdict_file" "VERDICT")

            if [ "$type" = "paper" ]; then
                rigor_depth=$(extract_field "$verdict_file" "RIGOR")
            else
                rigor_depth=$(extract_field "$verdict_file" "DEPTH")
            fi

            # Adopt curate's category decision as final (discovery's category is only a first-pass keyword classification, a fallback).
            # If a MISPLACED candidate was relocated, the verdict CATEGORY is changed to the target and
            # RELOCATED_FROM records the original category. If relocate fails, CATEGORY stays as the original, so it is a no-op.
            final_category=$(extract_field "$verdict_file" "CATEGORY" | tr -d '[:space:]')
            relocated_from=$(extract_field "$verdict_file" "RELOCATED_FROM" | tr -d '[:space:]')
            if [ -n "$final_category" ] && echo "$final_category" | grep -qE '^[a-z_]+$'; then
                category="$final_category"
            fi
            if [ -n "$relocated_from" ] && echo "$relocated_from" | grep -qE '^[a-z_]+$' && [ "$relocated_from" != "$category" ]; then
                rationale="[relocated: ${relocated_from}→${category}] ${rationale}"
            fi

            # Free text only, no structured format → DUPLICATE or FAILED
            if [ -z "$verdict" ]; then
                if grep -qi "already registered\|already exists\|duplicate" "$verdict_file" 2>/dev/null; then
                    verdict="DUPLICATE"
                    difficulty="—"; theme="—"; rigor_depth="—"; novelty="—"; fr="—"; summary_ko="—"
                    rationale="Already registered (auto-detected from free-text output)"
                else
                    verdict="CURATE_FAILED"
                    difficulty="—"; theme="—"; rigor_depth="—"; novelty="—"; fr="—"; summary_ko="—"
                    rationale="Curate agent returned no structured verdict"
                fi
            fi
        else
            difficulty="—"
            theme="—"
            rigor_depth="—"
            novelty="—"
            fr="—"
            summary_ko="—"
            verdict="CURATE_FAILED"
            rationale="Curate agent failed"
            progression="—"
        fi

        # sort key per verdict: CORE=1, KEEP=2, PERIPHERAL=3, REVIEW=4, MISPLACED=5, REMOVE=6, DUPLICATE=7, TOMBSTONED=8, FAILED=9
        case "$verdict" in
            CORE) sort_key=1 ;;
            KEEP) sort_key=2 ;;
            PERIPHERAL) sort_key=3 ;;
            REVIEW) sort_key=4 ;;
            MISPLACED) sort_key=5 ;;
            REMOVE) sort_key=6 ;;
            DUPLICATE) sort_key=7 ;;
            TOMBSTONED) sort_key=8 ;;
            TOMBSTONED_REPEAT) sort_key=8 ;;
            *) sort_key=9 ;;
        esac

        # TSV: sort_key, seq, type, category, title, difficulty, theme, rigor_depth, novelty, verdict, rationale, progression, fr, summary_ko
        printf '%d\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' \
            "$sort_key" "$seq" "$type" "$category" "$title" "$difficulty" "$theme" "$rigor_depth" "$novelty" "$verdict" "$rationale" "$progression" "$fr" "$summary_ko" \
            >> "$TRIAGE_TMP"
    done

    # sort by verdict
    SORTED_TMP=$(mktemp)
    sort -t$'\t' -k1,1n -k2,2n "$TRIAGE_TMP" > "$SORTED_TMP"

    # ─── assemble the final report ───
    {
        echo "# Daily Check — ${DATE_DISPLAY}"
        echo ""

        echo "## Triage Summary"
        echo ""

        # --- Register Now (CORE/KEEP) ---
        echo "### Register Now (CORE/KEEP)"
        echo ""
        echo "| # | Type | Category | Title | Diff | Theme | Rigor/Depth | Novel | Verdict |"
        echo "|---|------|----------|-------|------|-------|-------------|-------|---------|"

        awk -F'\t' '$10 == "CORE" || $10 == "KEEP" {
            printf "| %s | %s | %s | %s | %s | %s | %s | %s | **%s** |\n", $2, $3, $4, $5, $6, $7, $8, $9, $10
        }' "$SORTED_TMP"

        echo ""

        # --- Needs Review (PERIPHERAL/REVIEW/CURATE_FAILED) ---
        echo "### Needs Review (PERIPHERAL/REVIEW)"
        echo ""
        echo "| # | Type | Category | Title | Diff | Theme | Rigor/Depth | Novel | Verdict | Rationale |"
        echo "|---|------|----------|-------|------|-------|-------------|-------|---------|-----------|"

        awk -F'\t' '$10 == "PERIPHERAL" || $10 == "REVIEW" || $10 == "CURATE_FAILED" {
            printf "| %s | %s | %s | %s | %s | %s | %s | %s | %s | %s |\n", $2, $3, $4, $5, $6, $7, $8, $9, $10, $11
        }' "$SORTED_TMP"

        echo ""

        # --- Recommend Skip (REMOVE/MISPLACED) ---
        echo "### Recommend Skip (REMOVE/MISPLACED)"
        echo ""
        echo "| # | Type | Category | Title | Verdict | Rationale |"
        echo "|---|------|----------|-------|---------|-----------|"

        awk -F'\t' '$10 == "REMOVE" || $10 == "MISPLACED" {
            printf "| %s | %s | %s | %s | %s | %s |\n", $2, $3, $4, $5, $10, $11
        }' "$SORTED_TMP"

        echo ""

        # --- Already Registered (DUPLICATE) ---
        echo "### Already Registered (DUPLICATE)"
        echo ""
        echo "| # | Type | Category | Title | Rationale |"
        echo "|---|------|----------|-------|-----------|"

        awk -F'\t' '$10 == "DUPLICATE" {
            printf "| %s | %s | %s | %s | %s |\n", $2, $3, $4, $5, $11
        }' "$SORTED_TMP"

        echo ""

        # --- Previously Removed, Reappeared (TOMBSTONED — not re-evaluated) ---
        echo "### Previously Removed, Reappeared (TOMBSTONED — not re-evaluated)"
        echo ""
        echo "A doc tombstoned in removed.json was caught again by discovery. It is rejected at the add stage anyway, so it is recorded without curating — the point is to let a human decide whether it has become worth reconsidering (e.g. a v2·increased citations). To keep the signal sharp, a reappearance is listed in full only on its **first sighting, or after a gap longer than ${RECENT_REAPPEAR_DAYS} days**; a doc that keeps re-surfacing within that window is collapsed into the one-line count below (it was already recorded on a prior run)."
        echo ""
        echo "| # | Type | Category | Title | Rationale |"
        echo "|---|------|----------|-------|-----------|"

        awk -F'\t' '$10 == "TOMBSTONED" {
            printf "| %s | %s | %s | %s | %s |\n", $2, $3, $4, $5, $11
        }' "$SORTED_TMP"

        echo ""

        # Within-window repeats: collapse to one line instead of a full row per item.
        repeat_n=$(awk -F'\t' '$10 == "TOMBSTONED_REPEAT"' "$SORTED_TMP" | wc -l | tr -d ' ')
        if [ "${repeat_n:-0}" -gt 0 ]; then
            repeat_titles=$(awk -F'\t' '$10 == "TOMBSTONED_REPEAT" { printf "%s (%s); ", $5, $4 }' "$SORTED_TMP" | sed 's/; $//')
            echo "_Suppressed — ${repeat_n} previously-tombstoned item(s) re-surfaced within the last ${RECENT_REAPPEAR_DAYS} days (already recorded on a prior run):_ ${repeat_titles}"
            echo ""
        fi

        echo "---"
        echo ""

        # --- Detailed Candidates (raw md content + inline verdict) ---
        echo "## Detailed Candidates"
        echo ""

        if [ -f "$RAW_MD" ]; then
            # extract the content after ## New Content Candidates from the raw md (excluding the header)
            sed -n '/^## New Content Candidates/,$ p' "$RAW_MD" | tail -n +2

            echo ""

            # inline verdict + progression mapping info for each candidate
            echo "### Curate Verdicts & Progression (inline reference)"
            echo ""

            while IFS=$'\t' read -r _sk seq type category title difficulty theme rd novelty verdict rationale progression fr _summary_ko; do
                if [ "$type" = "paper" ]; then
                    echo "- **#${seq}** \`[${difficulty} | Theme:${theme} | Rigor:${rd} | Novel:${novelty} | FR:${fr} | ${verdict}]\` ${rationale}"
                else
                    echo "- **#${seq}** \`[${difficulty} | Theme:${theme} | Depth:${rd} | Novel:${novelty} | FR:${fr} | ${verdict}]\` ${rationale}"
                fi
                if [ -n "$progression" ] && [ "$progression" != "—" ]; then
                    echo "  - ↳ Progression: ${progression}"
                fi
            done < "$SORTED_TMP"
        else
            echo "(Raw markdown not available)"
        fi

        echo ""
        echo "---"
        echo ""

        # --- Statistics ---
        echo "## Statistics"
        echo ""

        total_lines=$(wc -l < "$SORTED_TMP")
        paper_total=$(awk -F'\t' '$3 == "paper"' "$SORTED_TMP" | wc -l)
        blog_total=$(awk -F'\t' '$3 == "blog"' "$SORTED_TMP" | wc -l)
        core_count=$(awk -F'\t' '$10 == "CORE"' "$SORTED_TMP" | wc -l)
        keep_count=$(awk -F'\t' '$10 == "KEEP"' "$SORTED_TMP" | wc -l)
        peripheral_count=$(awk -F'\t' '$10 == "PERIPHERAL"' "$SORTED_TMP" | wc -l)
        review_count=$(awk -F'\t' '$10 == "REVIEW"' "$SORTED_TMP" | wc -l)
        remove_count=$(awk -F'\t' '$10 == "REMOVE"' "$SORTED_TMP" | wc -l)
        misplaced_count=$(awk -F'\t' '$10 == "MISPLACED"' "$SORTED_TMP" | wc -l)
        failed_count=$(awk -F'\t' '$10 == "CURATE_FAILED"' "$SORTED_TMP" | wc -l)
        duplicate_count=$(awk -F'\t' '$10 == "DUPLICATE"' "$SORTED_TMP" | wc -l)
        tombstoned_count=$(awk -F'\t' '$10 == "TOMBSTONED"' "$SORTED_TMP" | wc -l | tr -d ' ')
        tombstoned_repeat_count=$(awk -F'\t' '$10 == "TOMBSTONED_REPEAT"' "$SORTED_TMP" | wc -l | tr -d ' ')
        tombstoned_total=$((tombstoned_count + tombstoned_repeat_count))
        tomb_suffix=""
        [ "${tombstoned_repeat_count:-0}" -gt 0 ] && tomb_suffix=" (${tombstoned_repeat_count} suppressed)"
        fr_y_count=$(awk -F'\t' '$13 == "Y"' "$SORTED_TMP" | wc -l)
        fr_n_count=$(awk -F'\t' '$13 == "N"' "$SORTED_TMP" | wc -l)

        echo "- **Total**: ${total_lines} candidates (Papers ${paper_total} / Blogs ${blog_total})"
        echo "- **Verdict distribution**: CORE ${core_count} / KEEP ${keep_count} / PERIPHERAL ${peripheral_count} / REVIEW ${review_count} / MISPLACED ${misplaced_count} / REMOVE ${remove_count} / DUPLICATE ${duplicate_count} / TOMBSTONED ${tombstoned_total}${tomb_suffix} / FAILED ${failed_count}"
        echo "- **Flywheel-Relevance**: FR=Y ${fr_y_count} / FR=N ${fr_n_count} (FR=N→REVIEW cap; horizon categories foundations/model_training exempt)"
        echo "- **Dedup gate**: ${GATE_DUP} duplicate + ${GATE_TOMB} tombstoned cut before judging → ${CURATE_TOTAL} new candidate(s) judged"
        echo ""

        echo "## Scan Metadata"
        echo ""
        echo "- **Pipeline**: discovery → dedup/tombstone gate → verdicts → report"
        echo "- **Verdicts**: ${CURATE_SUCCESS}/${CURATE_TOTAL} new candidate(s) carry a structured verdict"
        echo "- **Timestamp**: $(TZ=Asia/Seoul date '+%Y-%m-%d %H:%M:%S KST')"

    } > "$FINAL_FILE"

    rm -f "$TRIAGE_TMP" "$SORTED_TMP"

    FINAL_SIZE=$(stat -c%s "$FINAL_FILE" 2>/dev/null || echo 0)
    echo "Final report: $FINAL_FILE ($(stat -c%s "$FINAL_FILE") bytes)"

    # The report, _raw/ and _candidates/ go to the state branch, so a later run or a second
    # checkout reads the night as this one left it.
    publish_state

    echo "CORE/KEEP to draft: $((core_count + keep_count)) (CORE ${core_count} / KEEP ${keep_count})"
    for f in "$CAND_DIR"/*.verdict; do
        [ -f "$f" ] || continue
        case "$(grep "^VERDICT:" "$f" | tail -1 | sed 's/^VERDICT: *//')" in
            CORE|KEEP) echo "  $(basename "$f" .verdict)" ;;
        esac
    done
}

# ================================================================
# publish — after the drafts
# ================================================================
# The queue's per-item metadata is built here, from the candidate JSON and the verdict, rather
# than written by hand. Everything in it is decided before drafting, and a field re-typed is a
# field mistyped — the queue shows `summary_ko` and moves files by `target_path`, so a wrong value
# is a misplaced document. The draft's only contribution is `<stem>.target`, the one value that
# does not exist before the document is written.
#
# Nothing here reaches main — daily_check/ is ignored there and is the state branch's worktree.
# A draft reaches main only as a document in the daily-news PR, after a person approves it.
cmd_publish() {
    [ -d "$STAGE_DIR" ] || { echo "Nothing staged in ${STAGE_DIR}."; return 0; }

    local missing=0
    for target_file in "$STAGE_DIR"/*.target; do
        [ -e "$target_file" ] || continue
        stem=$(basename "$target_file" .target)
        [ -f "$STAGE_DIR/${stem}.md" ] || { echo "  ! ${stem}.target has no ${stem}.md"; missing=$((missing + 1)); }
        [ -f "$CAND_DIR/${stem}.json" ] || { echo "  ! ${stem}.target has no candidate ${CAND_DIR}/${stem}.json"; missing=$((missing + 1)); }
    done
    [ "$missing" -eq 0 ] || { echo "FATAL: ${missing} draft(s) incomplete — fix them and run publish again."; exit 1; }

    META_N=0
    for target_file in "$STAGE_DIR"/*.target; do
        [ -e "$target_file" ] || continue
        stem=$(basename "$target_file" .target)
        cand="$CAND_DIR/${stem}.json"
        verdict="$CAND_DIR/${stem}.verdict"
        [ -f "$cand" ] || { echo "  ! no candidate for ${stem}, skipping"; continue; }
        [ -f "$STAGE_DIR/${stem}.md" ] || { echo "  ! no draft for ${stem}, skipping"; continue; }

        field() { grep "^$1:" "$verdict" 2>/dev/null | tail -1 | sed "s/^$1: *//"; }

        jq -n \
            --argjson c "$(cat "$cand")" \
            --arg target "$(head -1 "$target_file" | tr -d '[:space:]')" \
            --arg verdict "$(field VERDICT)" \
            --arg difficulty "$(field DIFFICULTY)" \
            --arg theme_fit "$(field THEME)" \
            --arg rigor_or_depth "$(field RIGOR)$(field DEPTH)" \
            --arg novelty "$(field NOVELTY)" \
            --arg summary_ko "$(field SUMMARY_KO)" \
            --arg category "$(field CATEGORY)" \
            --arg rationale "$(field RATIONALE)" \
            --arg progression "$(field PROGRESSION)" \
            '{seq: ($c.seq // 0), type: ($c.type // "paper"), title: ($c.title // ""),
              url: ($c.url // (if $c.arxiv_id then "https://arxiv.org/abs/" + $c.arxiv_id else "" end)),
              authors: ($c.authors // ""), source: ($c.source // $c.venue // ""),
              category: (if $category == "" then ($c.category // "") else $category end),
              verdict: $verdict, difficulty: $difficulty,
              theme_fit: $theme_fit, rigor_or_depth: $rigor_or_depth, novelty: $novelty, summary_ko: $summary_ko,
              rationale: $rationale, progression: $progression, target_path: $target}' \
            > "$STAGE_DIR/${stem}.meta.json"
        # Folded into target_path above — a leftover .target would keep the date directory
        # non-empty after its last draft is judged, so the queue could never remove it.
        rm -f "$target_file"
        META_N=$((META_N + 1))
    done
    echo "Queue metadata written for ${META_N} draft(s)."
    python3 scripts/pop_daily_queue.py --status || true

    if [ "$META_N" -gt 0 ] && ! grep -q "^## Staged for approval" "$FINAL_FILE"; then
        {
            echo ""
            echo "## Staged for approval"
            echo ""
            echo "${META_N} draft(s) written to \`${STAGE_DIR}/\`. None of them is in \`catalog.json\` yet."
            echo "Run the \`daily-news\` skill to walk the queue — approve moves the document into its"
            echo "category and wires its progression, reject discards the draft and leaves a tombstone."
        } >> "$FINAL_FILE"
    fi

    publish_state
}

case "${1:-}" in
    prepare) cmd_prepare ;;
    gate)    cmd_gate ;;
    report)  cmd_report ;;
    publish) cmd_publish ;;
    *) echo "usage: $0 prepare|gate|report|publish" >&2; exit 2 ;;
esac
