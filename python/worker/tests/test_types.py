# Drishti Engines · first-party engines by contract.
#
# Copyright (c) 2026 Ashutosh Sinha <ajsinha@gmail.com>.
# All rights reserved.
#
# PROPRIETARY AND CONFIDENTIAL.
#
# This file is the confidential and proprietary property of Ashutosh Sinha.
# Unauthorised copying, use, modification, distribution or disclosure of this
# file, via any medium, is strictly prohibited except with the express prior
# written permission of the copyright holder.
#
# See the LICENSE file in the root of this repository for the full terms.

"""The one type word table (M8 Z5b): every word has one Arrow type, the parameterised words are checked, and the output check names the
column that differs."""
import datetime
import decimal

import pyarrow as pa
import pytest

from drishti_engine_python import ComputeError, frames, manifest

PLAIN = {"float64": pa.float64(), "int64": pa.int64(), "bool": pa.bool_(), "utf8": pa.string(), "date32": pa.date32(),
         "timestamp_us_utc": pa.timestamp("us", tz="UTC"), "dict_utf8": pa.dictionary(pa.int32(), pa.string())}


@pytest.mark.parametrize("word", sorted(PLAIN))
def test_a_plain_word_is_its_arrow_type(word):
    assert manifest.type_of(word).equals(PLAIN[word])


@pytest.mark.parametrize("word,expected", [("decimal128(18,4)", pa.decimal128(18, 4)), ("decimal128( 38 , 0 )", pa.decimal128(38, 0)),
                                           ("decimal128(1,1)", pa.decimal128(1, 1)), ("list_float64[509]", pa.list_(pa.float64(), 509)),
                                           ("list_float64[100000]", pa.list_(pa.float64(), 100000)), ("list_float64[1]", pa.list_(pa.float64(), 1))])
def test_a_parameterised_word_carries_its_numbers(word, expected):
    assert manifest.type_of(word).equals(expected)


@pytest.mark.parametrize("word", ["decimal128(39,2)", "decimal128(5,6)", "decimal128(0,0)", "decimal128(10)", "list_float64[0]", "list_float64[100001]",
                                  "list_float64[]", "float32", "string", "timestamp"])
def test_a_word_that_is_not_one_is_refused_in_words(word):
    with pytest.raises(ValueError, match="is not a type word"):
        manifest.type_of(word)


def test_every_type_survives_the_ipc_file_with_nulls_and_empty_tables(tmp_path):
    t = pa.table({
        "d": pa.array([datetime.date(2026, 12, 14), None], pa.date32()),
        "ts": pa.array([datetime.datetime(2026, 12, 14, 1, 2, 3, 456789, tzinfo=datetime.timezone.utc), None], pa.timestamp("us", tz="UTC")),
        "dec": pa.array([decimal.Decimal("12.3400"), None], pa.decimal128(18, 4)),
        "dict": pa.array(["a", None], pa.string()).dictionary_encode(),
        "vec": pa.array([[1.0, float("nan"), 3.0], None], pa.list_(pa.float64(), 3)),
        "i": pa.array([1, None], pa.int64()), "f": pa.array([float("nan"), None], pa.float64()), "b": pa.array([True, None], pa.bool_()),
        "s": pa.array(["x", None], pa.string())})
    for table in (t, t.slice(0, 0)):
        frames.write_ipc_file(table, tmp_path / "t.arrow")
        got = pa.ipc.open_file(pa.memory_map(str(tmp_path / "t.arrow"))).read_all()
        assert got.schema.equals(table.schema) and got.num_rows == table.num_rows
        if table.num_rows:
            assert got["d"].to_pylist() == table["d"].to_pylist() and got["dec"].to_pylist() == table["dec"].to_pylist()
            assert got["dict"].to_pylist() == ["a", None] and got["vec"].to_pylist()[1] is None


@pytest.mark.parametrize("word,table", [("date32", pa.table({"c": pa.array([datetime.date(2026, 1, 1)], pa.date32())})),
                                        ("decimal128(10,2)", pa.table({"c": pa.array([decimal.Decimal("1.50")], pa.decimal128(10, 2))})),
                                        ("dict_utf8", pa.table({"c": pa.array(["a"]).dictionary_encode()})),
                                        ("list_float64[2]", pa.table({"c": pa.array([[1.0, 2.0]], pa.list_(pa.float64(), 2))})),
                                        ("timestamp_us_utc", pa.table({"c": pa.array([1], pa.timestamp("us", tz="UTC"))}))])
def test_check_output_accepts_each_type_and_refuses_another(word, table):
    assert manifest.check_output(table, {"c": word}).column_names == ["c"]
    with pytest.raises(ComputeError, match="^PYT-4003: the column c is .*, the function declares " + word.replace("(", r"\(").replace(")", r"\)").replace("[", r"\[").replace("]", r"\]")):
        manifest.check_output(pa.table({"c": pa.array([1], pa.int64())}), {"c": word})


def test_a_dictionary_with_two_dictionaries_is_unified_for_the_ipc_file(tmp_path):
    a = pa.table({"c": pa.array(["x", "y"]).dictionary_encode()})
    b = pa.table({"c": pa.array(["z"]).dictionary_encode()})
    frames.write_ipc_file(pa.concat_tables([a, b]), tmp_path / "t.arrow")
    got = pa.ipc.open_file(pa.memory_map(str(tmp_path / "t.arrow"))).read_all()
    assert got["c"].to_pylist() == ["x", "y", "z"]
