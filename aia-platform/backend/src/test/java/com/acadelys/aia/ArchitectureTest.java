package com.acadelys.aia;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;

/**
 * Architecture gates (architecture doc §10.1) — enforced from phase P0 so
 * module discipline never erodes. Rules grow with each phase (layering
 * inside modules, cross-module access via application APIs only, etc.).
 */
@AnalyzeClasses(packages = "com.acadelys.aia", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule modulesAreFreeOfCycles =
            slices().matching("com.acadelys.aia.(*)..").should().beFreeOfCycles();

    @ArchTest
    static final ArchRule onlyStorageInfrastructureTouchesTheAwsSdk =
            noClasses().that().resideOutsideOfPackage("..infrastructure.storage..")
                    .should().dependOnClassesThat().resideInAPackage("software.amazon.awssdk..")
                    .because("application code must depend on ObjectStoragePort, never on S3 directly (ADR-6)");

    @ArchTest
    static final ArchRule noStandardStreams =
            GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS
                    .because("use SLF4J structured logging");

    @ArchTest
    static final ArchRule noJavaUtilLogging =
            GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

    @ArchTest
    static final ArchRule noJodaTime = GeneralCodingRules.NO_CLASSES_SHOULD_USE_JODATIME;
}
