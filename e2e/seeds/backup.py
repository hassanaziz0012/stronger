"""Test 07: the base history, but in pounds, so a restore that forgets the setting shows kg."""

import importlib.util
from pathlib import Path


def build(b):
    path = Path(__file__).with_name("base.py")
    spec = importlib.util.spec_from_file_location("stronger_seed_base_for_backup", path)
    base = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(base)
    base.build(b)
    b.settings(unit="LB")
