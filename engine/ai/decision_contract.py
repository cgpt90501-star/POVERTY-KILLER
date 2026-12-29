"""Provider-neutral AI decision data contract.

Contains only transport-independent result types. No model, prompt, API,
credential, market-data source, or execution client is defined here.
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum


class AIDecision(str, Enum):
    BUY = "BUY"
    SELL = "SELL"
    WAIT = "WAIT"


@dataclass(frozen=True)
class AIResult:
    decision: AIDecision
    confidence: float
    rationale: str
    invalidation: str
    source_candle_id: str
    entry_price: float | None = None
    stop_loss: float | None = None
    take_profit: float | None = None
    suggested_lot: float | None = None
    setup_strength: str = "unknown"
    input_tokens: int = 0
    output_tokens: int = 0
