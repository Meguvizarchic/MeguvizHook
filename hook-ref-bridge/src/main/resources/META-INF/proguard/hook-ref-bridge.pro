# Optional Ref 1.2 methods and RawResolution accessors are discovered once by name.
-keepclassmembers class io.github.jichuo1.meguviz.ref.scope.CodeScope {
    public io.github.jichuo1.meguviz.ref.scope.RawResolution resolveRaw(io.github.jichuo1.meguviz.ref.api.query.QuerySpec);
    public boolean isCurrent(java.lang.ClassLoader, java.lang.String, long);
}
-keep,allowoptimization class io.github.jichuo1.meguviz.ref.scope.RawResolution {
    public io.github.jichuo1.meguviz.ref.api.result.ResolutionStatus status();
    public io.github.jichuo1.meguviz.ref.api.evidence.ResolutionReceipt receipt();
    public java.util.List members();
}
