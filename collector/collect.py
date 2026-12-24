#!/usr/bin/env python3
"""Entry point: python3 collector/collect.py [--dry-run] [--output file.json] [--only slug]"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from workpulse_collector.run import main  # noqa: E402

sys.exit(main())
