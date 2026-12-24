#!/usr/bin/env python3
"""Entry point so the uploader can be run by absolute path from any folder."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from workpulse_collector.upload_feed import main  # noqa: E402

sys.exit(main())
