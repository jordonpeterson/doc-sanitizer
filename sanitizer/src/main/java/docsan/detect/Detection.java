package docsan.detect;

import docsan.log.LogCode;

/**
 * The result of {@link TypeDetector#detect}.
 *
 * @param type    what the content is
 * @param reason  why it is refused; null exactly when {@code type} is not a refusal
 * @param numbers numbers logged with {@code reason} (a member index, say); empty otherwise
 */
public record Detection(DetectedType type, LogCode reason, long[] numbers) {
    public Detection {
        if (type == null || (reason == null) == type.refused()) {
            throw new IllegalArgumentException("a refusal and only a refusal has a reason");
        }
        numbers = numbers == null ? new long[0] : numbers.clone();
    }

    @Override
    public long[] numbers() {
        return numbers.clone();
    }

    static Detection of(DetectedType type) {
        return new Detection(type, null, null);
    }

    static Detection refused(DetectedType type, LogCode reason, long... numbers) {
        return new Detection(type, reason, numbers);
    }
}
