"""«Recordarme…» en el menú de un mensaje: opciones rápidas de recordatorio."""

from datetime import datetime

from app import reminders


def _ts(*args):
    return datetime(*args).timestamp()


def test_presets_a_la_manana_incluyen_esta_noche_y_manana():
    now = _ts(2026, 12, 21, 10, 0)
    labels = dict(reminders.quick_presets(now))
    assert labels["En 20 minutos"] == int(now + 20 * 60)
    assert labels["En 1 hora"] == int(now + 3600)
    assert labels["En 3 horas"] == int(now + 3 * 3600)
    assert labels["Esta noche, a las 20:00"] == int(_ts(2026, 12, 21, 20, 0))
    assert labels["Mañana, a las 9:00"] == int(_ts(2026, 12, 22, 9, 0))


def test_presets_de_noche_no_ofrecen_esta_noche():
    labels = [label for label, _ in reminders.quick_presets(_ts(2026, 12, 21, 19, 0))]
    assert "Esta noche, a las 20:00" not in labels
    assert labels[-1] == "Mañana, a las 9:00"


def test_presets_cruzan_fin_de_mes_y_estan_ordenados():
    now = _ts(2026, 12, 31, 23, 30)
    presets = reminders.quick_presets(now)
    assert dict(presets)["Mañana, a las 9:00"] == int(_ts(2027, 1, 1, 9, 0))
    times = [t for _, t in presets]
    assert times == sorted(times) and all(t > now for t in times)


def test_recordatorio_del_mensaje_se_guarda_con_el_chat(tmp_path):
    path = str(tmp_path / "recordatorios.json")
    at = reminders.quick_presets(_ts(2026, 12, 21, 10, 0))[1][1]
    reminders.add_reminder(at, "Ana: pasame el presupuesto", "5491100000000@s.whatsapp.net", "Ana", path=path)
    items = reminders.list_reminders(path)
    assert items[0]["chat_jid"] == "5491100000000@s.whatsapp.net"
    assert items[0]["text"] == "Ana: pasame el presupuesto"
    assert reminders.pop_due(now=at + 1, path=path)[0]["chat_name"] == "Ana"
