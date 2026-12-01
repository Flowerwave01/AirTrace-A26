function Get-AirTraceJava {
    if ($env:JAVA_HOME) {
        $java = Join-Path $env:JAVA_HOME 'bin\java.exe'
        if (Test-Path -LiteralPath $java -PathType Leaf) {
            return $java
        }
        throw 'JAVA_HOME must point to an installed JDK 21 directory.'
    }

    $java = Get-Command java.exe -CommandType Application -ErrorAction SilentlyContinue
    if ($java) {
        return $java.Source
    }
    throw 'Install JDK 21 and set JAVA_HOME or put its bin directory on PATH.'
}
