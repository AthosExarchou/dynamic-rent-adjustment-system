package gr.hua.dit.dras.dto;

import org.springframework.data.domain.Page;

import java.util.List;
import java.util.function.Function;

/**
 * Paginated public listing results with market-average metadata.
 */
public record ListingFilterPageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last,
        Double avgPricePerM2
) {

    public static <S, T> ListingFilterPageResponse<T> from(Page<S> page, Function<S, T> mapper, Double avgPricePerM2) {
        return new ListingFilterPageResponse<>(
                page.getContent().stream().map(mapper).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast(),
                avgPricePerM2
        );
    }
}
