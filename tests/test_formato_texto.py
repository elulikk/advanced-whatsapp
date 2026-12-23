"""Formato de WhatsApp en los mensajes: *negrita*, _cursiva_, ~tachado~ y monoespaciado."""
from app import wa_format


def html(text):
    return wa_format.to_html(text, "#00f")


def test_formatos_basicos_y_anidados():
    assert html("*hola* _che_ ~no~") == "<b>hola</b> <i>che</i> <s>no</s>"
    assert html("¡*_ojo_*!") == "¡<b><i>ojo</i></b>!"
    assert html("*uno*\n*dos*") == "<b>uno</b><br/><b>dos</b>"
    assert html('"*ya*"') == "&quot;<b>ya</b>&quot;"


def test_lo_que_no_es_formato_queda_igual():
    for text in ("mi_archivo_final.txt", "2*3*4", "* uno * ", "**", "*sin cerrar", "~ 5 ~", "*corta\nda*"):
        assert wa_format.strip(text) == text
    assert "<b>" not in html("<b>")


def test_las_direcciones_no_se_tocan():
    url = "https://ejemplo.com/_a_/b~c~?x=*1*"
    assert f'href="{url}"' in html(url)
    assert wa_format.strip(url) == url
    out = html("_mirá https://ejemplo.com/x_")
    assert out.startswith("<i>") and 'href="https://ejemplo.com/x"' in out and out.endswith("</a></i>")
    assert 'href="https://ejemplo.com/id_"' in html("https://ejemplo.com/id_")


def test_monoespaciado_no_interpreta_nada_adentro():
    out = html("```\n*a*  <x>\n_b_\n```")
    assert "<b>" not in out and "<i>" not in out and "*a*  &lt;x&gt;<br/>_b_" in out
    assert wa_format.strip("usá `git log` y *listo*") == "usá git log y listo"
