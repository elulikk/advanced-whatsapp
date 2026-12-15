"""
Advanced WhatsApp - Uso y costo de la IA (como las estadísticas de ERIK)
=======================================================================
Ajustes › Inteligencia artificial › «Uso y costo de la IA»: cuántas llamadas, tokens, costo estimado y demora, por
función y por modelo, en el período elegido. Abajo se cargan los precios de cada modelo (USD por millón de tokens);
al guardarlos se recalcula el costo de lo ya anotado.
"""

import time
from datetime import datetime

from PySide6.QtCore import Qt
from PySide6.QtWidgets import (
    QAbstractItemView, QComboBox, QDialog, QDoubleSpinBox, QHBoxLayout, QHeaderView, QLabel, QPushButton,
    QTableWidget, QTableWidgetItem, QTabWidget, QVBoxLayout, QWidget,
)

from app.ai import usage
from app.ui.theme import C

PERIODS = [("Hoy", "today"), ("Últimos 7 días", 7), ("Últimos 30 días", 30), ("Este mes", "month"), ("Todo", None)]


def _since(period) -> float:
    now = datetime.now()
    if period == "today":
        return datetime(now.year, now.month, now.day).timestamp()
    if period == "month":
        return datetime(now.year, now.month, 1).timestamp()
    if period is None:
        return 0.0
    return time.time() - period * 86400


def fmt_cost(value: float, unpriced: int) -> str:
    if unpriced and not value:
        return "sin precio"
    text = f"US$ {value:.4f}" if value < 1 else f"US$ {value:.2f}"
    return text + (" + sin precio" if unpriced else "")


def fmt_tokens(n: int) -> str:
    return f"{n / 1_000_000:.2f} M" if n >= 1_000_000 else f"{n / 1000:.1f} k" if n >= 1000 else str(n)


class AIUsageDialog(QDialog):
    def __init__(self, parent=None, config=None):
        super().__init__(parent)
        self._config = config
        self.setWindowTitle("Uso y costo de la IA")
        self.resize(820, 560)
        lay = QVBoxLayout(self)

        top = QHBoxLayout()
        top.addWidget(QLabel("Período:"))
        self.period = QComboBox()
        for label, _ in PERIODS:
            self.period.addItem(label)
        self.period.setCurrentIndex(2)
        self.period.currentIndexChanged.connect(self.refresh)
        top.addWidget(self.period)
        top.addStretch()
        self.total = QLabel()
        self.total.setStyleSheet(f"font-weight: 600; color: {C['text']};")
        top.addWidget(self.total)
        lay.addLayout(top)

        self.tabs = QTabWidget()
        self.by_function = self._table(["Función", "Llamadas", "Fallidas", "Tokens entrada", "Tokens salida",
                                        "Costo", "Demora prom."])
        self.by_model = self._table(["Modelo", "Llamadas", "Fallidas", "Tokens entrada", "Tokens salida",
                                     "Costo", "Demora prom."])
        self.tabs.addTab(self.by_function, "Por función")
        self.tabs.addTab(self.by_model, "Por modelo")
        self.tabs.addTab(self._prices_tab(), "Precios")
        lay.addWidget(self.tabs, 1)

        hint = QLabel("Se anota cada llamada que hace esta PC. El costo es una estimación con los precios que cargues "
                      "en «Precios»; los modelos sin precio no suman (no se inventa).")
        hint.setObjectName("hint")
        hint.setWordWrap(True)
        lay.addWidget(hint)
        bottom = QHBoxLayout()
        bottom.addStretch()
        close = QPushButton("Cerrar")
        close.clicked.connect(self.accept)
        bottom.addWidget(close)
        lay.addLayout(bottom)
        self.refresh()

    @staticmethod
    def _table(headers) -> QTableWidget:
        t = QTableWidget(0, len(headers))
        t.setHorizontalHeaderLabels(headers)
        t.verticalHeader().setVisible(False)
        t.setEditTriggers(QAbstractItemView.NoEditTriggers)
        t.setSelectionBehavior(QAbstractItemView.SelectRows)
        t.horizontalHeader().setSectionResizeMode(0, QHeaderView.Stretch)
        for i in range(1, len(headers)):
            t.horizontalHeader().setSectionResizeMode(i, QHeaderView.ResizeToContents)
        return t

    def refresh(self, *_):
        rows = usage.calls(_since(PERIODS[self.period.currentIndex()][1]))
        total_cost = sum(r["cost_usd"] or 0 for r in rows)
        unpriced = sum(1 for r in rows if r["cost_usd"] is None)
        self.total.setText(f"{len(rows)} llamadas · {fmt_cost(total_cost, unpriced)}")
        self._fill(self.by_function, usage.summarize(rows, "function"), lambda k: usage.FUNCTIONS.get(k, k))
        self._fill(self.by_model, usage.summarize(rows, "model"), lambda k: k)

    @staticmethod
    def _fill(table: QTableWidget, groups, label):
        table.setRowCount(len(groups))
        for i, g in enumerate(groups):
            values = [label(g["key"]), str(g["calls"]), str(g["failed"]) if g["failed"] else "",
                      fmt_tokens(g["tokens_in"]), fmt_tokens(g["tokens_out"]), fmt_cost(g["cost"], g["unpriced"]),
                      f"{g['avg_seconds']:.1f} s"]
            for j, v in enumerate(values):
                item = QTableWidgetItem(v)
                if j:
                    item.setTextAlignment(Qt.AlignRight | Qt.AlignVCenter)
                if j == 2 and g["failed"]:
                    item.setForeground(Qt.red)
                table.setItem(i, j, item)

    # ── Precios ──
    def _prices_tab(self) -> QWidget:
        w = QWidget()
        lay = QVBoxLayout(w)
        lay.addWidget(QLabel("USD por millón de tokens, como los publica cada proveedor. Aparecen los modelos ya usados."))
        self.prices = QTableWidget(0, 3)
        self.prices.setHorizontalHeaderLabels(["Modelo", "Entrada", "Salida"])
        self.prices.verticalHeader().setVisible(False)
        self.prices.horizontalHeader().setSectionResizeMode(0, QHeaderView.Stretch)
        lay.addWidget(self.prices, 1)
        row = QHBoxLayout()
        self.saved = QLabel()
        row.addWidget(self.saved)
        row.addStretch()
        save = QPushButton("Guardar precios")
        save.setObjectName("btnPrimary")
        save.clicked.connect(self._save_prices)
        row.addWidget(save)
        lay.addLayout(row)
        table = usage.prices()
        models = sorted(set(usage.models_seen()) | set(table))
        self.prices.setRowCount(len(models))
        for i, m in enumerate(models):
            self.prices.setItem(i, 0, QTableWidgetItem(m))
            self.prices.item(i, 0).setFlags(Qt.ItemIsEnabled)
            p_in, p_out = table.get(m.lower(), (0.0, 0.0))
            for j, v in ((1, p_in), (2, p_out)):
                spin = QDoubleSpinBox()
                spin.setDecimals(3)
                spin.setRange(0, 1000)
                spin.setValue(v)
                self.prices.setCellWidget(i, j, spin)
        return w

    def _save_prices(self):
        table = {}
        for i in range(self.prices.rowCount()):
            p_in, p_out = self.prices.cellWidget(i, 1).value(), self.prices.cellWidget(i, 2).value()
            if p_in or p_out:
                table[self.prices.item(i, 0).text()] = (p_in, p_out)
        ok = usage.save_prices(table)
        if ok and self._config is not None:
            # El panel de ajustes guarda su copia de config.ini entera: que no pise los precios recién guardados
            if self._config.has_section(usage.PRICES_SECTION):
                self._config.remove_section(usage.PRICES_SECTION)
            self._config.add_section(usage.PRICES_SECTION)
            for model, (p_in, p_out) in table.items():
                self._config.set(usage.PRICES_SECTION, model.lower(), f"{p_in:g}, {p_out:g}")
        self.saved.setText("Precios guardados." if ok else "No se pudieron guardar los precios.")
        self.refresh()
