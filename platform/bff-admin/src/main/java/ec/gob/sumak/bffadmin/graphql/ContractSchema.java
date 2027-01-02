package ec.gob.sumak.bffadmin.graphql;

import graphql.language.AstPrinter;
import graphql.language.Definition;
import graphql.language.DirectiveDefinition;
import graphql.language.Document;
import graphql.language.NamedNode;
import graphql.language.ObjectTypeDefinition;
import graphql.language.ObjectTypeExtensionDefinition;
import graphql.language.ScalarTypeDefinition;
import graphql.language.SchemaDefinition;
import graphql.parser.Parser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

/**
 * Joins the packaged GraphQL contracts, which are each a complete schema, into one. A repeated
 * {@code schema}, scalar or directive declaration is kept once and must be identical apart from its
 * description. The fields of a repeated root type become an extension of it. Any other repeated
 * type is left in place, so loading the schema fails.
 */
final class ContractSchema {
  private static final List<String> CONTRACTS =
      List.of(
          "identity-v1.graphqls",
          "config-v1.graphqls",
          "notification-v1.graphqls",
          "incident-v1.graphqls",
          "geo-v1.graphqls",
          "budget-v1.graphqls",
          "works-v1.graphqls",
          "media-v1.graphqls",
          "voting-v1.graphqls",
          "engagement-v1.graphqls");
  private static final Set<String> ROOT_TYPES = Set.of("Query", "Mutation");

  private ContractSchema() {}

  static Resource load(boolean registrationEnabled) {
    var documents = new ArrayList<String>();
    CONTRACTS.forEach(name -> documents.add(read("contracts/graphql/" + name)));
    if (registrationEnabled) {
      documents.add(read("contracts/graphql/citizen-registration-v1.graphqls"));
    }
    return new ByteArrayResource(merge(documents).getBytes(StandardCharsets.UTF_8));
  }

  static String merge(List<String> documents) {
    var merged = new ArrayList<Definition>();
    var shared = new HashMap<String, String>();
    var roots = new java.util.HashSet<String>();
    for (String document : documents) {
      for (Definition<?> definition : new Parser().parseDocument(document).getDefinitions()) {
        if (definition instanceof SchemaDefinition
            || definition instanceof ScalarTypeDefinition
            || definition instanceof DirectiveDefinition) {
          String key =
              definition.getClass().getSimpleName()
                  + (definition instanceof NamedNode<?> named ? " " + named.getName() : "");
          String declared = AstPrinter.printAstCompact(undescribed(definition));
          String previous = shared.putIfAbsent(key, declared);
          if (previous == null) {
            merged.add(definition);
          } else if (!previous.equals(declared)) {
            throw new IllegalStateException("contracts declare " + key + " differently");
          }
        } else if (definition instanceof ObjectTypeDefinition type
            && ROOT_TYPES.contains(type.getName())
            && !roots.add(type.getName())) {
          merged.add(extension(type));
        } else {
          merged.add(definition);
        }
      }
    }
    return AstPrinter.printAst(Document.newDocument().definitions(merged).build());
  }

  private static Definition<?> undescribed(Definition<?> definition) {
    return switch (definition) {
      case SchemaDefinition schema -> schema.transform(builder -> builder.description(null));
      case ScalarTypeDefinition scalar -> scalar.transform(builder -> builder.description(null));
      case DirectiveDefinition directive ->
          directive.transform(builder -> builder.description(null));
      default -> definition;
    };
  }

  private static ObjectTypeExtensionDefinition extension(ObjectTypeDefinition type) {
    return ObjectTypeExtensionDefinition.newObjectTypeExtensionDefinition()
        .name(type.getName())
        .implementz(type.getImplements())
        .directives(type.getDirectives())
        .fieldDefinitions(type.getFieldDefinitions())
        .build();
  }

  private static String read(String path) {
    try (var contract = new ClassPathResource(path).getInputStream()) {
      return new String(contract.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException missing) {
      throw new UncheckedIOException(missing);
    }
  }
}
