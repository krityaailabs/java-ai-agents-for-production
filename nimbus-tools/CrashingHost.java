/**
 * A host that dies: it starts the tools server over stdio as its child, waits five seconds and
 * is gone, without stopping anything. For lecture 11.6. Run it from the repository folder:
 *
 *   java nimbus-tools/CrashingHost.java
 *   java nimbus-tools/CrashingHost.java --nimbus.tools.end-with-host=false
 *   java nimbus-tools/CrashingHost.java stop 12345      stops a server that such a crash left behind
 *
 * To see what is left behind:  jps -l | grep -c nimbus-tools
 */
public class CrashingHost {

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("stop")) {
            boolean stopped = ProcessHandle.of(Long.parseLong(args[1])).map(ProcessHandle::destroyForcibly).orElse(false);
            System.out.println(stopped ? "Stopped process " + args[1] + "." : "There is no process " + args[1] + ".");
            return;
        }
        var command = new java.util.ArrayList<>(java.util.List.of("java", "-jar",
                "nimbus-tools/target/nimbus-tools-0.1.0.jar", "--spring.profiles.active=stdio"));
        command.addAll(java.util.List.of(args));
        Process server = new ProcessBuilder(command).redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start();
        System.out.println("Started the tools server as process " + server.pid() + ". This host dies in five seconds.");
        Thread.sleep(5000);
        // No clean-up runs after this line: the same as a crash.
        Runtime.getRuntime().halt(1);
    }

}
