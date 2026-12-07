package io.github.xleaptic;

/**
 * Optional mono-frequency BIA estimates. These are not values transmitted by the scale and
 * are not medical measurements. Profile changes deliberately recompute only scale-originated rows.
 */
final class BodyCompositionEstimator {
    static final class Estimate {
        double fat, water, muscle, visceral, bmr;
    }

    private BodyCompositionEstimator() { }

    static Estimate calculate(double weight, double height, int age, String sex, double impedance) {
        boolean male = "male".equals(sex), female = "female".equals(sex);
        if ((!male && !female) || weight < 20 || weight > 300 || height < 100 || height > 230
                || age < 1 || age > 120 || impedance < 1 || impedance > 3000) return null;

        double lean = (height * 9.058 / 100) * (height / 100) + weight * 0.32 + 12.226
                - impedance * 0.0068 - age * 0.0542;
        double correction = male && weight < 61 ? 0.98
                : female && weight > 60 ? (height > 160 ? 0.96 * 1.03 : 0.96)
                : female && weight < 50 ? (height > 160 ? 1.02 * 1.03 : 1.02) : 1.0;
        double constant = female ? (age <= 49 ? 9.25 : 7.25) : 0.8;
        double fat = (1 - ((lean - constant) * correction) / weight) * 100;
        fat = clamp(fat > 63 ? 75 : fat, 5, 75);

        double water = (100 - fat) * 0.7;
        water = clamp(water * (water <= 50 ? 1.02 : 0.98), 35, 75);

        double bone = ((male ? 0.18016894 : 0.245691014) - lean * 0.05158) * -1;
        bone += bone > 2.2 ? 0.1 : -0.1;
        bone = clamp(bone, 0.5, 8);
        double muscle = clamp(weight - fat * 0.01 * weight - bone, 10, 120);

        double visceral;
        if (male) {
            visceral = height < weight * 1.6
                    ? weight * 305 / (48 - height * 0.4 + height * height * 0.0826) - 2.9 + age * 0.15
                    : (height * 0.143 - weight * (0.765 - height * 0.0015)) * -1 + age * 0.15 - 5;
        } else {
            visceral = weight > height * 0.5 - 13
                    ? weight * 500 / (height * 1.45 + height * 0.1158 * height - 120) - 6 + age * 0.07
                    : (height * 0.027 - weight * (0.691 - height * 0.0024)) * -1 + age * 0.07 - age;
        }

        // Mifflin–St Jeor is used for BMR rather than presenting an unknown vendor equation as fact.
        double bmr = 10 * weight + 6.25 * height - 5 * age + (male ? 5 : -161);
        Estimate result = new Estimate();
        result.fat = round(fat); result.water = round(water); result.muscle = round(muscle);
        result.visceral = round(clamp(visceral, 1, 50)); result.bmr = round(clamp(bmr, 500, 5000));
        return result;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
    private static double round(double value) { return Math.round(value * 100.0) / 100.0; }
}
