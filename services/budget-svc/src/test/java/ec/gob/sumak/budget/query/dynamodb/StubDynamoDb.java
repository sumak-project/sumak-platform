package ec.gob.sumak.budget.query.dynamodb;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/** Records the requests of the DynamoDB client and answers each operation from a script. */
final class StubDynamoDb {
  final List<Object> requests = new ArrayList<>();
  private Function<Object, Object> answer = request -> null;

  void answerWith(Function<Object, Object> answer) {
    this.answer = answer;
  }

  DynamoDbClient client() {
    return (DynamoDbClient)
        Proxy.newProxyInstance(
            DynamoDbClient.class.getClassLoader(),
            new Class<?>[] {DynamoDbClient.class},
            (proxy, method, args) -> {
              if (method.getName().equals("close")) {
                return null;
              }
              requests.add(args[0]);
              return answer.apply(args[0]);
            });
  }
}
