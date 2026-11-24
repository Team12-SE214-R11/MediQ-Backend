package com.mediq;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * Enforces the module rules of the Component Diagram (Architecture-And-Database-Design/02-Component-Diagram):
 * feature modules under {@code com.mediq.<module>} must not form dependency cycles.
 */
@AnalyzeClasses(packages = "com.mediq", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

	@ArchTest
	static final ArchRule modulesAreFreeOfCycles = slices()
			.matching("com.mediq.(*)..")
			.should().beFreeOfCycles();

}
