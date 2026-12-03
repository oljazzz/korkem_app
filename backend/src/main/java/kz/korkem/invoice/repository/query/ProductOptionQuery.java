package kz.korkem.invoice.repository.query;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Finds what can go on an invoice line: products without colours and every active colour, matched word by
 * word against the product name or the colour ("статус ақ" finds the white СТАТУС enamel).
 */
@Repository
@RequiredArgsConstructor
public class ProductOptionQuery {

    /**
     * A product, or one colour of it ({@code variantId} null for products without colours);
     * {@code timesBought}: on how many of the given client's invoices it appears.
     */
    public record Row(long productId, Long variantId, long timesBought) {}

    private final NamedParameterJdbcTemplate jdbc;

    /** In price-list order (category, product, colour); with a client, what they buy most comes first. */
    public List<Row> find(String text, Long categoryId, Long clientId, int limit) {
        SqlWhere where = new SqlWhere().param("limit", limit).param("clientId", clientId);
        String[] words = text.trim().split("\\s+");
        for (int i = 0; i < words.length; i++) {
            where.contains("(lower(pr.name) like :w" + i + " or lower(coalesce(v.name, '')) like :w" + i + ")", "w" + i, words[i]);
        }
        where.eq("pr.category_id", "categoryId", categoryId)
                // Products with active colours are listed only by colour; the rest as themselves
                .and("(v.id is not null or not exists (select 1 from product_variant x where x.product_id = pr.id and x.active))");
        return jdbc.query("""
                select pr.id as pid, v.id as vid, coalesce(f.n, 0) as n
                from product pr
                left join category c on c.id = pr.category_id
                left join product_variant v on v.product_id = pr.id and v.active
                left join (select l.product_id, l.variant_id, count(distinct i.id) as n
                           from invoice i join invoice_line l on l.invoice_id = i.id
                           where i.client_id = :clientId
                           group by l.product_id, l.variant_id) f
                       on f.product_id = pr.id and f.variant_id is not distinct from v.id
                """ + where.sql() + """
                 order by coalesce(f.n, 0) desc, c.sort_order nulls last, c.name nulls last, pr.sort_order nulls last, pr.name,
                          v.sort_order nulls last, v.id
                 limit :limit
                """, where.params(), (rs, n) -> new Row(rs.getLong("pid"), rs.getObject("vid", Long.class), rs.getLong("n")));
    }
}
