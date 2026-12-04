package beast.base.spec.inference.distribution;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class BernoulliTest {

    /** a Boolean parameter has no bounds; Bernoulli says so as other distributions do (#366) */
    @Test
    void noBoundsIsUnsupported() {
        Bernoulli bernoulli = new Bernoulli();
        assertThrows(UnsupportedOperationException.class, bernoulli::getLowerBoundOfParameter);
        assertThrows(UnsupportedOperationException.class, bernoulli::getUpperBoundOfParameter);
    }
}
