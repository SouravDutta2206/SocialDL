"""Runtime sys.path overlay and live hot-reload support for pure-Python extractors.

Kotlin stages verified updates under ``noBackupFilesDir/python_overrides/<lib>/<dir>/``:
1. ``apply_initial_overlays`` runs once right after ``Python.start()`` before any import.
2. ``hot_reload`` runs under ``PythonEngine.runExclusive`` so no extraction is in flight
   while ``sys.path`` and ``sys.modules`` (including dependent bridges) are swapped.
"""

import gc
import importlib
import importlib.metadata
import json
import os
import sys


def _probe_yt_dlp():
    import yt_dlp, yt_dlp.version
    return getattr(yt_dlp.version, "__version__", None), getattr(yt_dlp, "__file__", None)


def _probe_yt_dlp_ejs():
    import yt_dlp_ejs
    import yt_dlp_ejs.yt.solver  # noqa: F401 — proves compiled JS solver bundle is present
    try:
        version = importlib.metadata.version("yt-dlp-ejs")
    except Exception:
        version = getattr(yt_dlp_ejs, "__version__", None)
    return version, getattr(yt_dlp_ejs, "__file__", None)


def _probe_gallery_dl():
    import gallery_dl, gallery_dl.extractor, gallery_dl.version
    return getattr(gallery_dl.version, "__version__", None), getattr(gallery_dl, "__file__", None)


def _probe_instaloader():
    import instaloader
    return getattr(instaloader, "__version__", None), getattr(instaloader, "__file__", None)


# library_id -> (prefixes_to_evict, probe_fn)
_LIBRARIES = {
    "yt-dlp": (("yt_dlp", "yt_dlp_bridge"), _probe_yt_dlp),
    "yt-dlp-ejs": (("yt_dlp_ejs", "yt_dlp_bridge"), _probe_yt_dlp_ejs),
    "gallery-dl": (("gallery_dl", "common.gallery_dl_util", "gallery_dl_bridge", "twitter_bridge"), _probe_gallery_dl),
    "instaloader": (("instaloader", "instaloader_bridge"), _probe_instaloader),
}


def _norm(path):
    return os.path.normpath(str(path)) if path else None


def _clear_importer_caches(*paths):
    targets = {_norm(p) for p in paths if p}
    for key in list(sys.path_importer_cache):
        nk = _norm(key)
        if any(nk == t or nk.startswith(t + os.sep) for t in targets):
            sys.path_importer_cache.pop(key, None)
    importlib.invalidate_caches()


def _swap_paths(remove_dir, add_dir, prefixes):
    rem, add = _norm(remove_dir), _norm(add_dir)
    if rem:
        sys.path[:] = [p for p in sys.path if _norm(p) != rem]
    if add:
        sys.path[:] = [p for p in sys.path if _norm(p) != add]
        sys.path.insert(0, add)
    _clear_importer_caches(rem, add)
    for name in list(sys.modules):
        if any(name == p or name.startswith(p + ".") for p in prefixes):
            sys.modules.pop(name, None)


def apply_initial_overlays(paths_json: str) -> str:
    """Prepends valid persisted override directories onto ``sys.path`` at boot."""
    try:
        paths = json.loads(paths_json or "[]")
    except Exception as exc:
        return json.dumps({"ok": False, "error": str(exc)})

    applied = []
    for raw in paths:
        path = _norm(raw)
        if path and os.path.isdir(path):
            sys.path[:] = [p for p in sys.path if _norm(p) != path]
            sys.path.insert(0, path)
            applied.append(path)

    _clear_importer_caches(*applied)
    return json.dumps({"ok": True, "applied": applied})


def hot_reload(library_id: str, new_dir=None, old_dir=None) -> str:
    """Atomically swaps a library's override path, reloads modules, and rolls back on failure."""
    entry = _LIBRARIES.get(library_id)
    if not entry:
        return json.dumps({"ok": False, "error": f"Unsupported library_id: {library_id}"})
    prefixes, probe = entry
    new_dir, old_dir = _norm(new_dir), _norm(old_dir)

    if new_dir and not os.path.isdir(new_dir):
        return json.dumps({"ok": False, "error": f"Override directory does not exist: {new_dir}"})

    _swap_paths(old_dir, new_dir, prefixes)
    try:
        version, origin = probe()
        if not version:
            raise RuntimeError(f"{library_id} version is empty")
        if new_dir and origin:
            norm_origin = _norm(origin)
            if not (norm_origin == new_dir or norm_origin.startswith(new_dir + os.sep)):
                raise RuntimeError(f"{library_id} resolved from {origin} instead of {new_dir}")
        gc.collect()
        return json.dumps({"ok": True, "version": str(version)})
    except Exception as exc:
        rollback_dir = old_dir if (old_dir and os.path.isdir(old_dir)) else None
        _swap_paths(new_dir, rollback_dir, prefixes)
        try:
            probe()
        except Exception:
            pass
        gc.collect()
        return json.dumps({"ok": False, "error": f"{type(exc).__name__}: {exc}"})
