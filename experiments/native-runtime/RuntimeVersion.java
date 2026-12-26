/** Language families group compatible language releases. They are independent of language version numbers. */
public record RuntimeVersion(int runtimeGeneration, int languageFamily, int patch) {
    public RuntimeVersion {
        if (runtimeGeneration < 0 || languageFamily < 0 || patch < 0) throw new IllegalArgumentException("Negative version");
    }

    public static RuntimeVersion parse(String value) {
        var parts = value.split("\\.", -1);
        if (parts.length != 3) throw new IllegalArgumentException("Expected a.b.c runtime version");
        var version = new RuntimeVersion(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                Integer.parseInt(parts[2]));
        if (!version.toString().equals(value)) throw new IllegalArgumentException("Non-canonical runtime version");
        return version;
    }

    public boolean sameLine(RuntimeVersion other) {
        return runtimeGeneration == other.runtimeGeneration && languageFamily == other.languageFamily;
    }

    public boolean newerPatchThan(RuntimeVersion other) {
        return sameLine(other) && patch > other.patch;
    }

    @Override
    public String toString() {
        return runtimeGeneration + "." + languageFamily + "." + patch;
    }
}
