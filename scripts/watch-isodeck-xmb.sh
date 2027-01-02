#!/usr/bin/env bash
# Vigilancia de la copia de ISODECK-XMB fijada en external/ISODECK-XMB.
#
# Compara el commit fijado en OpenDeck (gitlink del submódulo) con el HEAD
# actual de la rama vigilada en el repositorio upstream, sin tocar el
# checkout salvo que se pida explícitamente --update.
#
# Uso:
#   scripts/watch-isodeck-xmb.sh              # comparar (hace fetch de metadatos si hay deriva)
#   scripts/watch-isodeck-xmb.sh --no-fetch   # comparar solo con ls-remote, sin fetch local
#   scripts/watch-isodeck-xmb.sh --json       # salida JSON por stdout (logs por stderr)
#   scripts/watch-isodeck-xmb.sh --update     # mover el submódulo a upstream/main (sin commit)
#   scripts/watch-isodeck-xmb.sh --help
#
# Códigos de salida:
#   0  la copia está al día (o --update aplicado correctamente)
#   3  hay commits nuevos en upstream (update available)
#   1  error (red, submódulo no inicializado sin gitlink, argumentos inválidos...)
#
# Variables de entorno (opcionales):
#   ISODECK_XMB_URL     URL upstream  (defecto: el remote configurado en .gitmodules)
#   ISODECK_XMB_BRANCH  Rama vigilada (defecto: main, como fija .gitmodules)
#   ISODECK_XMB_PATH    Ruta del submódulo (defecto: external/ISODECK-XMB)
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
SUBMODULE_PATH="${ISODECK_XMB_PATH:-external/ISODECK-XMB}"
BRANCH="${ISODECK_XMB_BRANCH:-main}"
UPSTREAM_URL="${ISODECK_XMB_URL:-}"

MODE_JSON=0
MODE_UPDATE=0
DO_FETCH=1

usage() {
    sed -n '2,23p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
}

while [ $# -gt 0 ]; do
    case "$1" in
        --json) MODE_JSON=1 ;;
        --update) MODE_UPDATE=1 ;;
        --no-fetch) DO_FETCH=0 ;;
        -h|--help) usage; exit 0 ;;
        *) echo "watch-isodeck-xmb: argumento desconocido: $1" >&2; usage >&2; exit 1 ;;
    esac
    shift
done

log() { [ "${MODE_JSON}" -eq 1 ] || printf '%s\n' "$*"; }
err() { printf '%s\n' "$*" >&2; }

json_escape() {
    # Escapa lo mínimo necesario para sujetos de commit de una sola línea.
    local s="$1"
    s=${s//\\/\\\\}
    s=${s//\"/\\\"}
    s=${s//$'\t'/ }
    printf '%s' "$s"
}

cd "${REPO_ROOT}" || { err "watch-isodeck-xmb: no se puede entrar en ${REPO_ROOT}"; exit 1; }

# --- URL upstream: env > .gitmodules > URL por defecto -----------------------
if [ -z "${UPSTREAM_URL}" ] && [ -f .gitmodules ]; then
    UPSTREAM_URL="$(git config -f .gitmodules --get "submodule.${SUBMODULE_PATH}.url" 2>/dev/null || true)"
fi
[ -n "${UPSTREAM_URL}" ] || UPSTREAM_URL="https://github.com/whiteh-hash/ISODECK-XMB.git"

# --- Commit fijado: checkout del submódulo o gitlink del índice --------------
PINNED_SHA=""
if [ -e "${SUBMODULE_PATH}/.git" ]; then
    PINNED_SHA="$(git -C "${SUBMODULE_PATH}" rev-parse HEAD 2>/dev/null || true)"
fi
if [ -z "${PINNED_SHA}" ]; then
    # Formato: 160000 <sha> 0	<path>
    PINNED_SHA="$(git ls-files -s -- "${SUBMODULE_PATH}" 2>/dev/null | awk 'NR==1 {print $2}')"
fi
if [ -z "${PINNED_SHA}" ]; then
    err "watch-isodeck-xmb: no se encontró el commit fijado de ${SUBMODULE_PATH}."
    err "Inicializa la copia con: git submodule update --init -- ${SUBMODULE_PATH}"
    exit 1
fi

# --- HEAD upstream ------------------------------------------------------------
UPSTREAM_SHA="$(git ls-remote "${UPSTREAM_URL}" "refs/heads/${BRANCH}" 2>/dev/null | awk 'NR==1 {print $1}')"
if [ -z "${UPSTREAM_SHA}" ]; then
    err "watch-isodeck-xmb: no se pudo consultar ${UPSTREAM_URL} (rama ${BRANCH}). Revisa la red."
    exit 1
fi

CHECKED_AT="$(date -u +%FT%TZ)"
STATUS="up_to_date"
[ "${PINNED_SHA}" != "${UPSTREAM_SHA}" ] && STATUS="update_available"

# --- Commits nuevos (solo metadatos; no mueve el checkout) --------------------
NEW_COMMITS_JSON=""
NEW_COMMITS_HUMAN=""
if [ "${STATUS}" = "update_available" ] && [ -e "${SUBMODULE_PATH}/.git" ]; then
    if [ "${DO_FETCH}" -eq 1 ] || [ "${MODE_UPDATE}" -eq 1 ]; then
        git -C "${SUBMODULE_PATH}" fetch --quiet origin "${BRANCH}" 2>/dev/null || true
    fi
    if git -C "${SUBMODULE_PATH}" cat-file -e "${PINNED_SHA}^{commit}" 2>/dev/null \
       && git -C "${SUBMODULE_PATH}" cat-file -e "FETCH_HEAD^{commit}" 2>/dev/null; then
        ENTRIES_JSON=""
        ENTRIES_HUMAN=""
        while IFS=$'\037' read -r c_sha c_subject; do
            [ -n "${c_sha}" ] || continue
            NEW_COMMITS_HUMAN="${NEW_COMMITS_HUMAN}  ${c_sha:0:7} ${c_subject}"$'\n'
            ENTRY="{\"sha\":\"${c_sha}\",\"subject\":\"$(json_escape "${c_subject}")\"}"
            ENTRIES_JSON="${ENTRIES_JSON:+${ENTRIES_JSON},}${ENTRY}"
        done < <(git -C "${SUBMODULE_PATH}" log --max-count=50 --format='%H%x1f%s' "${PINNED_SHA}..FETCH_HEAD" 2>/dev/null)
        NEW_COMMITS_JSON="${ENTRIES_JSON}"
        NEW_COMMITS_HUMAN="${ENTRIES_HUMAN}${NEW_COMMITS_HUMAN}"
    fi
fi

# --- --update: mover el submódulo (no hace commit en OpenDeck) ----------------
UPDATED="false"
if [ "${MODE_UPDATE}" -eq 1 ]; then
    if [ "${STATUS}" = "up_to_date" ]; then
        log "watch-isodeck-xmb: ya está en ${UPSTREAM_SHA:0:7}; nada que actualizar."
    else
        if [ ! -e "${SUBMODULE_PATH}/.git" ]; then
            git submodule update --init -- "${SUBMODULE_PATH}" >/dev/null 2>&1 || true
        fi
        if git -C "${SUBMODULE_PATH}" fetch --quiet origin "${BRANCH}" \
           && git -C "${SUBMODULE_PATH}" checkout --quiet "${UPSTREAM_SHA}"; then
            UPDATED="true"
            PINNED_SHA="${UPSTREAM_SHA}"
            STATUS="up_to_date"
            log "watch-isodeck-xmb: ${SUBMODULE_PATH} actualizado a ${UPSTREAM_SHA:0:7} (${BRANCH})."
            log "Revisa el cambio y fijarlo en OpenDeck con: git add ${SUBMODULE_PATH} && git commit"
        else
            err "watch-isodeck-xmb: no se pudo actualizar ${SUBMODULE_PATH} a ${UPSTREAM_SHA}."
            exit 1
        fi
    fi
fi

# --- Salida -------------------------------------------------------------------
if [ "${MODE_JSON}" -eq 1 ]; then
    printf '{"repository":"whiteh-hash/ISODECK-XMB","url":"%s","branch":"%s","submodule_path":"%s","pinned_sha":"%s","upstream_sha":"%s","status":"%s","updated":%s,"checked_at":"%s","new_commits":[%s]}\n' \
        "$(json_escape "${UPSTREAM_URL}")" \
        "$(json_escape "${BRANCH}")" \
        "$(json_escape "${SUBMODULE_PATH}")" \
        "${PINNED_SHA}" "${UPSTREAM_SHA}" "${STATUS}" "${UPDATED}" "${CHECKED_AT}" \
        "${NEW_COMMITS_JSON}"
else
    log "ISODECK-XMB vigilado: ${UPSTREAM_URL} (rama ${BRANCH})"
    log "  Copia fijada : ${PINNED_SHA:0:12}  (${SUBMODULE_PATH})"
    log "  Upstream     : ${UPSTREAM_SHA:0:12}"
    if [ "${STATUS}" = "up_to_date" ]; then
        log "  Estado       : UP_TO_DATE (sin cambios desde ${CHECKED_AT})"
    else
        log "  Estado       : UPDATE_AVAILABLE (detectado ${CHECKED_AT})"
        [ -n "${NEW_COMMITS_HUMAN}" ] && log "  Commits nuevos:"$'\n'"${NEW_COMMITS_HUMAN}"
        log "  Para fijar la copia nueva: scripts/watch-isodeck-xmb.sh --update"
    fi
fi

if [ "${UPDATED}" = "true" ] || [ "${STATUS}" = "up_to_date" ]; then
    exit 0
fi
exit 3
