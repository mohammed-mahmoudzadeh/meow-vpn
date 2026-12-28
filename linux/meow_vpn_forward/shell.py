"""System-wide proxy variables for new terminals (bash, zsh, sh and fish)."""
import shutil
from pathlib import Path

from .config import NAME

PROFILE = Path(f"/etc/profile.d/{NAME}.sh")  # login shells and graphical sessions
FISH = Path(f"/etc/fish/conf.d/{NAME}.fish")
# Interactive non-login shells do not read profile.d, so these get a marked block.
RC_FILES = (Path("/etc/bash.bashrc"), Path("/etc/bashrc"), Path("/etc/zsh/zshrc"), Path("/etc/zshrc"))
BEGIN = f"# >>> {NAME} >>>\n"
END = f"# <<< {NAME} <<<\n"
CONDITION = f"systemctl is-active --quiet {NAME} 2>/dev/null"


def _write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text)
    path.chmod(0o644)


def _without_block(text):
    start = text.find(BEGIN)
    end = text.find(END)
    if start < 0 or end < start:
        return text
    return text[:start] + text[end + len(END):]


def enable():
    disable()
    _write(PROFILE, f'if {CONDITION}; then\n    eval "$({NAME} env)"\nfi\n')
    if shutil.which("fish"):
        _write(FISH, f"if {CONDITION}\n    {NAME} env --fish | source\nend\n")
    for rc in RC_FILES:
        if rc.exists():
            text = rc.read_text()
            if text and not text.endswith("\n"):
                text += "\n"
            rc.write_text(f"{text}{BEGIN}[ -r {PROFILE} ] && . {PROFILE}\n{END}")


def disable():
    for path in (PROFILE, FISH):
        if path.exists():
            path.unlink()
    for rc in RC_FILES:
        if rc.exists():
            text = rc.read_text()
            cleaned = _without_block(text)
            if cleaned != text:
                rc.write_text(cleaned)
