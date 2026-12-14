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

"""The result's Arrow types are the contract's four, whatever Polars 2 hands out."""
import pyarrow as pa
import pytest

from drishti_engine_python import ComputeError, frame

pytestmark = pytest.mark.polars


def test_polars_types_become_exactly_the_contracts_arrow_types():
    import polars as pl
    frame.bind()
    df = pl.DataFrame({"f": [1.5, None], "i": [1, None], "b": [True, None], "s": ["a", None]}, schema={"f": pl.Float64, "i": pl.Int64, "b": pl.Boolean, "s": pl.String})
    t = frame.to_contract_arrow(df)
    assert [f.type for f in t.schema] == [pa.float64(), pa.int64(), pa.bool_(), pa.string()]
    assert t.to_pydict() == {"f": [1.5, None], "i": [1, None], "b": [True, None], "s": ["a", None]}
    assert all(c.num_chunks == 1 for c in t.columns)


def test_text_is_never_large_string_or_string_view():
    import polars as pl
    frame.bind()
    t = frame.to_contract_arrow(pl.DataFrame({"s": ["x" * 40, "y", None]}))
    assert t.schema.field("s").type == pa.string()


def test_another_dtype_is_refused_in_words_naming_the_column():
    import datetime
    import polars as pl
    frame.bind()
    with pytest.raises(ComputeError, match=r"^PYT-4002: frame columns are float64, int64, bool or string; when is Date"):
        frame.to_contract_arrow(pl.DataFrame({"when": [datetime.date(2026, 1, 1)]}))
    with pytest.raises(ComputeError, match=r"^PYT-4002: frame columns are float64, int64, bool or string; n is Int32"):
        frame.to_contract_arrow(pl.DataFrame({"n": pl.Series([1], dtype=pl.Int32)}))
