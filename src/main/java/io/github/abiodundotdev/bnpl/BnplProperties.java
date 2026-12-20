package io.github.abiodundotdev.bnpl;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Credit and pricing limits, bound from application.yml under "bnpl". */
@ConfigurationProperties("bnpl")
public record BnplProperties(BigDecimal customerLimit, BigDecimal maxOrderAmount, BigDecimal merchantDiscountRate) {
    public BnplProperties {
        if (customerLimit == null) customerLimit = new BigDecimal("500000");
        if (maxOrderAmount == null) maxOrderAmount = new BigDecimal("250000");
        if (merchantDiscountRate == null) merchantDiscountRate = new BigDecimal("0.04");
    }
}
