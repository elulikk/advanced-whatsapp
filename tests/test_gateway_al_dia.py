"""El gateway se pone al día con todo lo pendiente y no descarta mensajes reales de grupos.

No hay tests del gateway completo (necesita WhatsApp): se extraen las funciones de server.js y se corren en Node
contra un socket simulado.
"""
import json
import shutil
import subprocess
from pathlib import Path

import pytest

SERVER = Path(__file__).resolve().parent.parent / "gateway" / "server.js"
NODE = shutil.which("node")
pytestmark = pytest.mark.skipif(not NODE, reason="hace falta Node")


def funcion(nombre: str) -> str:
    """Código de una función de primer nivel de server.js (termina en la primera «}» sin sangría)."""
    codigo = SERVER.read_text(encoding="utf-8").replace("\r\n", "\n")
    inicio = codigo.index(f"function {nombre}(")
    return codigo[inicio:codigo.index("\n}\n", inicio) + 3]


def correr(js: str):
    r = subprocess.run([NODE, "--input-type=module", "-"], input=js, capture_output=True, text=True,
                       encoding="utf-8", timeout=30)
    assert r.returncode == 0, r.stderr
    return json.loads(r.stdout.strip().splitlines()[-1])


SOCKET = """
import { EventEmitter } from 'node:events';
console.log = () => {};
const OFFLINE_BATCH_SIZE = 100, OFFLINE_BATCH_DEBOUNCE_MS = 20;
const espera = (ms) => new Promise(r => setTimeout(r, ms));
const ws = new EventEmitter(); ws.isOpen = true;
const enviados = [], acks = [], procesados = [];
const s = { ws, sendNode: async (n) => { enviados.push(n); }, sendMessageAck: async (n) => { acks.push(n.attrs.id); } };
ws.on('CB:message', (n) => procesados.push(n.attrs.id));
const llega = (tag, attrs) => { const n = { tag, attrs }; ws.emit('frame', n); ws.emit(`CB:${tag}`, n); };
const fin = (o) => process.stdout.write(JSON.stringify(o) + '\\n');
"""


def test_pide_tandas_hasta_vaciar_la_cola():
    r = correr(SOCKET + funcion("attachOfflineCatchUp") + """
attachOfflineCatchUp(s);
ws.emit('CB:ib,,offline_preview', {});
const pedidos = [];
for (let tanda = 0; tanda < 3; tanda++) {
    for (let i = 0; i < 100; i++) llega('receipt', { id: `${tanda}-${i}`, offline: '1' });
    await espera(60);
    pedidos.push(enviados.length);
}
ws.emit('CB:ib,,offline', {});
for (let i = 0; i < 5; i++) llega('receipt', { id: `vivo-${i}` });
await espera(60);
fin({ pedidos, total: enviados.length, pedido: enviados[0].content[0] });
""")
    assert r["pedidos"] == [1, 2, 3]
    assert r["total"] == 3          # al terminar no se piden más
    assert r["pedido"] == {"tag": "offline_batch", "attrs": {"count": "100"}}


def test_si_falla_el_pedido_se_reintenta():
    r = correr(SOCKET + funcion("attachOfflineCatchUp") + """
console.error = () => {};
let fallas = 2;
s.sendNode = async (n) => { if (fallas-- > 0) throw new Error('corte'); enviados.push(n); };
attachOfflineCatchUp(s);
ws.emit('CB:ib,,offline_preview', {});
llega('receipt', { id: 'a', offline: '1' });
await espera(150);
fin({ total: enviados.length });
""")
    assert r["total"] == 1


def test_los_estados_se_confirman_y_se_procesan():
    r = correr(SOCKET + funcion("attachOfflineCatchUp") + """
attachOfflineCatchUp(s);
llega('status', { id: 'E1', from: 'status@broadcast', participant: '1@lid', type: 'media' });
llega('status', { id: 'E2', from: '123@newsletter' });
await espera(30);
fin({ acks, procesados });
""")
    assert r["acks"] == ["E1", "E2"]     # sin confirmar, WhatsApp retiene todos los mensajes que siguen
    assert r["procesados"] == ["E1"]


@pytest.mark.parametrize("mensaje, esperado", [
    ({"senderKeyDistributionMessage": {}, "extendedTextMessage": {"text": "hola"}}, ["text", "hola"]),
    ({"senderKeyDistributionMessage": {}, "imageMessage": {"caption": "promo"}}, ["image", "promo"]),
    ({"senderKeyDistributionMessage": {}, "videoMessage": {}}, ["video", ""]),
    ({"senderKeyDistributionMessage": {}, "messageContextInfo": {}}, None),
    ({"senderKeyDistributionMessage": {}, "reactionMessage": {"text": "x"}}, None),
    ({"senderKeyDistributionMessage": {}, "albumMessage": {}}, None),
])
def test_clave_de_grupo_pegada_al_mensaje(mensaje, esperado):
    r = correr("const sock = null;\n" + funcion("extractMessageDetails") +
               f"const d = extractMessageDetails({{ message: {json.dumps(mensaje)} }});\n"
               "console.log(JSON.stringify(d && [d.mediaType, d.text]));")
    assert r == esperado
