import org.gradle.api.Project

/**
 * Get the version name from the current environment or use the fallback.
 * It will look for a environment variable called KHYLO_VERSION first.
 * Next it will look for a property called "khylo.version" and lastly it will use the fallback.
 * If the version in the environment starts with a "v" prefix it will be removed.
 *
 * Sample output:
 * v2.0.0 -> 2.0.0
 * null -> 0.0.0-dev.1 (unless different fallback set)
 */
fun Project.getVersionName(fallback: String = "0.0.0-dev.1") =
	getProperty("khylo.version")
		?.removePrefix("v")
		?: fallback

/**
 * The Android version code for a Khylo build number, V<YY>.<MM>.<NN>: YY * 1,000,000 + MM * 10,000 + NN * 100.
 * The hundreds place leaves room for a fix to the same build. Every later number is a bigger code, which is what
 * lets Android accept an update (a code that goes down is refused).
 *
 * V26.12.17 -> 26121700
 * V26.12.18 -> 26121800
 * V27.01.01 -> 27010100
 *
 * Throws on anything else, including the old DEV-V... shapes, so a build never quietly gets a wrong code.
 */
fun khyloVersionCode(build: String): Int {
	val match = Regex("""^V(\d{2})\.(\d{2})\.(\d{2})$""").matchEntire(build)
		?: throw org.gradle.api.GradleException("khylo.build \"$build\" is not in the form V<YY>.<MM>.<NN>, for example V26.12.17")
	val (year, month, count) = match.destructured.toList().map(String::toInt)
	if (month !in 1..12) throw org.gradle.api.GradleException("khylo.build \"$build\": the month must be 01 to 12")
	if (count < 1) throw org.gradle.api.GradleException("khylo.build \"$build\": the count starts at 01")
	return year * 1_000_000 + month * 10_000 + count * 100
}
