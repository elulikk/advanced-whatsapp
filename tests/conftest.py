"""Configuración común de las pruebas."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import pytest


@pytest.fixture(autouse=True, scope="session")
def _uso_ia_aparte(tmp_path_factory):
    """Las pruebas de IA anotan su uso: que vaya a un archivo temporal y no al uso_ia.db real del usuario."""
    from app.ai import usage
    usage.use_file(str(tmp_path_factory.mktemp("uso_ia") / "uso_ia.db"))
    yield
