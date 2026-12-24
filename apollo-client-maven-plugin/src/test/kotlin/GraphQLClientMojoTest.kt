package com.github.aoudiamoncef.apollo.plugin

import com.apollographql.apollo.compiler.OperationIdsGenerator
import com.apollographql.apollo.compiler.TargetLanguage
import com.apollographql.apollo.compiler.Transform
import com.apollographql.apollo.compiler.codegen.java.JavaOutput
import com.apollographql.apollo.compiler.operationoutput.OperationDescriptor
import com.apollographql.apollo.compiler.operationoutput.OperationId
import com.github.aoudiamoncef.apollo.plugin.config.CompilationUnit
import com.github.aoudiamoncef.apollo.plugin.config.CompilerParams
import com.github.aoudiamoncef.apollo.plugin.config.ScalarMapping
import com.github.aoudiamoncef.apollo.plugin.config.Service
import com.squareup.javapoet.ClassName
import com.squareup.javapoet.JavaFile
import com.squareup.javapoet.TypeSpec
import org.apache.maven.model.Build
import org.apache.maven.plugin.MojoExecutionException
import org.apache.maven.project.MavenProject
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class GraphQLClientMojoTest {
    @TempDir
    lateinit var dir: File

    @BeforeEach
    fun writeQuery() {
        dir.resolve("GetEvent.graphql").writeText("query GetEvent { event { id startsOn } }")
    }

    @Test
    fun `generates java sources from an SDL schema with a scalar adapter`() {
        writeSchema()

        val source = generate()

        assertThat(source).contains("LocalDate startsOn", "new com.example.LocalDateAdapter()")
    }

    @Test
    fun `applies a custom java output transform`() {
        writeSchema()

        val source = generate("javaOutputTransformClass" to DeprecateEveryFile::class.java.name)

        assertThat(source).contains("@Deprecated\npublic class GetEventQuery")
    }

    @Test
    fun `applies a custom operation id generator`() {
        writeSchema()

        val source = generate("operationIdGeneratorClass" to NameAsId::class.java.name)

        assertThat(source).contains("OPERATION_ID = \"id-of-GetEvent\"")
    }

    @Test
    fun `fails with a clear message when there is no schema`() {
        assertThatThrownBy { generate() }
            .isInstanceOf(MojoExecutionException::class.java)
            .hasMessageContaining("No schema found for service: events")
    }

    private fun writeSchema() {
        dir.resolve("schema.sdl").writeText(
            """
            scalar Date
            type Query { event: Event }
            type Event { id: ID! startsOn: Date! }
            """.trimIndent(),
        )
    }

    private fun generate(vararg params: Pair<String, Any>): String {
        val date = ScalarMapping().with("targetName" to "java.time.LocalDate", "expression" to "new com.example.LocalDateAdapter()")
        val compilerParams =
            CompilerParams().with(
                "scalarsMapping" to mapOf("Date" to date),
                "targetLanguage" to TargetLanguage.JAVA,
                "packageName" to "com.example",
                *params,
            )
        val unit = CompilationUnit().with("name" to "events", "compilerParams" to compilerParams)
        val service = Service().with("sourceFolder" to dir, "compilationUnit" to unit)
        val project =
            MavenProject().apply {
                groupId = "com.example"
                build = Build().apply { directory = dir.resolve("target").path }
            }

        GraphQLClientMojo().with("project" to project, "services" to mapOf("events" to service)).execute()

        return dir
            .resolve("target")
            .walk()
            .filter { it.extension == "java" }
            .joinToString("\n") { it.readText() }
    }

    // Maven injects parameters by field name, so the test does the same.
    private fun <T : Any> T.with(vararg fields: Pair<String, Any>): T =
        apply {
            fields.forEach { (name, value) ->
                javaClass
                    .getDeclaredField(name)
                    .apply { isAccessible = true }
                    .set(this, value)
            }
        }

    class NameAsId : OperationIdsGenerator {
        override fun generate(operationDescriptors: List<OperationDescriptor>): List<OperationId> =
            operationDescriptors.map { OperationId("id-of-${it.name}", it.name) }
    }

    class DeprecateEveryFile : Transform<JavaOutput> {
        override fun transform(input: JavaOutput): JavaOutput =
            JavaOutput(
                input.javaFiles.map { file ->
                    val type: TypeSpec =
                        file.typeSpec
                            .toBuilder()
                            .addAnnotation(ClassName.get("java.lang", "Deprecated"))
                            .build()
                    JavaFile.builder(file.packageName, type).build()
                },
                input.codegenMetadata,
            )
    }
}
