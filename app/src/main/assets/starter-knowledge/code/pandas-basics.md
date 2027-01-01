# Python data basics with pandas

## Setup and loading
```python
import pandas as pd
df = pd.read_csv("data.csv", parse_dates=["date"])
df.head(); df.shape; df.dtypes; df.info(); df.describe()
```
Other readers: `read_excel`, `read_json`, `read_parquet`. Write with `df.to_csv("out.csv", index=False)`.

## Selecting
- Column: `df["price"]`; several: `df[["price", "qty"]]`.
- By label: `df.loc[rows, cols]`; by position: `df.iloc[0:5, 0:3]`.
- Filter: `df[(df["price"] > 10) & (df["country"] == "ES")]`. Use `&`, `|`, `~` with parentheses, not `and`, `or`.
- `df.query("price > 10 and country == 'ES'")` is a readable alternative.
- `df["x"].isin(["a", "b"])`, `df["name"].str.contains("abc", case=False, na=False)`.

## Cleaning
- Missing values: `df.isna().sum()`, `dropna(subset=[...])`, `fillna({"qty": 0})`.
- Duplicates: `df.drop_duplicates(subset=["id"])`.
- Types: `df["qty"] = pd.to_numeric(df["qty"], errors="coerce")`; `astype("category")` saves memory.
- Rename: `df.rename(columns={"old": "new"})`. Strip text: `df["name"].str.strip().str.lower()`.

## New columns
```python
df["total"] = df["price"] * df["qty"]
df["month"] = df["date"].dt.to_period("M")
df["band"] = pd.cut(df["price"], bins=[0, 10, 50, 1000], labels=["low", "mid", "high"])
```
Prefer vectorised operations over `apply` with row loops.

## Grouping and combining
```python
summary = df.groupby("country").agg(orders=("id", "count"), revenue=("total", "sum")).reset_index()
pivot = df.pivot_table(index="month", columns="country", values="total", aggfunc="sum", fill_value=0)
merged = orders.merge(customers, on="customer_id", how="left", validate="m:1")
combined = pd.concat([a, b], ignore_index=True)
```
Check row counts before and after a merge; unexpected growth usually means duplicate keys.

## Sorting and time series
- `df.sort_values(["country", "total"], ascending=[True, False])`.
- `df.set_index("date").resample("W")["total"].sum()`; `rolling(7).mean()` for moving averages.

## Habits
- Never modify a slice in place; use `.loc` or work on `.copy()` to avoid `SettingWithCopyWarning`.
- Keep raw data untouched and write cleaned data to a new file.
- Check results with small examples; print `df.shape` after each major step.
- Plot quickly with `df["total"].plot()` (needs matplotlib).
