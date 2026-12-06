-- Colours grouped so far were numbered in text order: 1, 10, 11, ... 2, 20.
-- Renumber them by their leading number (2 before 10), then by name, as the grouping now does.
-- Only products whose colours are still in that text order are touched, so a hand-made order stays.
with untouched as (
    select product_id
    from product_variant
    group by product_id
    having bool_or(name ~ '^\s*\d')
       and array_agg(id order by sort_order nulls last, id) = array_agg(id order by lower(name) collate "C", id)
),
renumbered as (
    select v.id,
           row_number() over (
               partition by v.product_id
               order by substring(v.name from '^\s*(\d{1,9})')::int nulls last, lower(v.name) collate "C", v.id) as n
    from product_variant v
    join untouched u on u.product_id = v.product_id
)
update product_variant v
set sort_order = r.n
from renumbered r
where r.id = v.id;
