from datetime import datetime

import pytest

from ai_service.draft_time import SHANGHAI, model_time, request_time, resolved_draft_time


NOW = datetime(2026, 12, 31, 23, 50, tzinfo=SHANGHAI)
GENERATED = "2027-01-01T10:00:00+08:00"


@pytest.mark.parametrize(("text", "expected"), [
    ("明天凌晨十二点零五分签到", "2027-01-01T00:05:00+08:00"),
    ("后天上午九点零一分出发", "2027-01-02T09:01:00+08:00"),
    ("下周一下午２：３０至４：３０开会", "2027-01-04T14:30:00+08:00"),
    ("星期天晚上八点半", "2027-01-03T20:30:00+08:00"),
    ("2028年2月29日中午十二点", "2028-02-29T12:00:00+08:00"),
])
def test_explicit_time_overrides_model(text, expected):
    assert resolved_draft_time(text, NOW, GENERATED) == expected


@pytest.mark.parametrize("text", [
    "明天或后天上午十点开会", "周五或者下周一下午两点开会",
    "明天上午十点还是后天下午三点", "明天１０：００或１１：００",
])
def test_alternatives_are_not_decided_by_model(text):
    assert resolved_draft_time(text, NOW, GENERATED) == ""


@pytest.mark.parametrize("text", [
    "明天上午一二点", "明天八点六十分", "2027年2月29日10:00",
    "明天25:00", "明天纽约时间10:00", "明天10:00签到，11:00开会",
])
def test_no_local_guess_for_invalid_or_multiple_clocks(text):
    assert request_time(text, NOW) == ""


@pytest.mark.parametrize("value", [
    "2027-01-01T10:00:00+18:01", "2027-02-29T10:00Z", "2027-01-01T24:00Z",
    "2027-01-01T10:00Z/待定", "2027-01-01T10:00Z/2027-02-30T10:00Z",
    "2027-01-01T10:00Z/2027-01-01T11:00Z/2027-01-01T12:00Z",
])
def test_invalid_model_time_is_not_scheduled(value):
    assert model_time(value) == ""


def test_valid_iso_interval_uses_start():
    assert model_time("2027-01-01T10:00+08:00 / 2027-01-01T11:00+08:00") == GENERATED
