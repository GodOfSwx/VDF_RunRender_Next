"""Compatibility entry point for compact projectile references."""
import runpy
from pathlib import Path
if __name__=="__main__":runpy.run_path(str(Path(__file__).with_name("generate-flight-presets.py")),run_name="__main__")
