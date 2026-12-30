import json
import os
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Any

RISK_ORDER = {"none": 0, "low": 1, "medium": 2, "high": 3}
DEFAULT_RULES_PATH = Path(__file__).parent.parent / "config" / "rules.json"


@dataclass(frozen=True)
class Classification:
    risk_level: str
    matched_rule: str | None = None


def load_rules(path: str | Path | None = None) -> dict[str, list[dict[str, Any]]]:
    rules_path = Path(path or os.getenv("RULES_PATH", str(DEFAULT_RULES_PATH)))
    try:
        data = json.loads(rules_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise RuntimeError(f"Unable to load classifier rules from {rules_path}") from exc
    if not isinstance(data, dict):
        raise ValueError("Classifier rules must be a JSON object grouped by category")

    for category, category_rules in data.items():
        if not isinstance(category_rules, list):
            raise ValueError(f"Rules for {category} must be a list")
        for rule in category_rules:
            if (
                not isinstance(rule, dict)
                or not isinstance(rule.get("id"), str)
                or rule.get("risk_level") not in RISK_ORDER
                or not isinstance(rule.get("patterns"), list)
                or not rule["patterns"]
            ):
                raise ValueError(f"Invalid classifier rule in category {category}")
            for pattern in rule["patterns"]:
                if not isinstance(pattern, str):
                    raise ValueError(f"Patterns in {category} must be strings")
                try:
                    re.compile(pattern, re.IGNORECASE)
                except re.error as exc:
                    raise ValueError(f"Invalid regex in category {category}: {exc}") from exc
    return data


def classify(event: dict[str, Any], rules: dict[str, list[dict[str, Any]]] | None = None) -> Classification:
    configured_rules = rules if rules is not None else load_rules()
    text = f"{event.get('title', '')}\n{event.get('content', '')}"
    matches: list[tuple[int, str]] = []
    for category, category_rules in configured_rules.items():
        for rule in category_rules:
            if any(re.search(pattern, text, re.IGNORECASE) for pattern in rule["patterns"]):
                matches.append(
                    (
                        RISK_ORDER[rule["risk_level"]],
                        f"{category}:{rule['id']}",
                    )
                )
    if not matches:
        return Classification(risk_level="none")
    score, matched_rule = max(matches, key=lambda match: match[0])
    return Classification(risk_level=next(level for level, value in RISK_ORDER.items() if value == score), matched_rule=matched_rule)


def classify_with_llm(event: dict[str, Any]) -> Classification | None:
    if os.getenv("ENABLE_LLM_CLASSIFIER", "false").lower() != "true":
        return None
    raise RuntimeError("LLM classification is enabled but no provider is configured")
