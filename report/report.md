# MiniJava 解释器性能优化报告

## Overview

本报告针对基于 ANTLR 树遍历的 MiniJava 解释器，分析其性能瓶颈并提出优化方案

解释器以 `MiniJavaObject` 统一装箱所有值，用 `HashMap` 链管理作用域，用字符串进行类型标识和方法分派

主要瓶颈：普遍对象装箱、String 驱动的类型系统、HashMap 符号表查找、重复方法分派解析

## Analysis

### 对象池与缓存

#### theoretical basis

所有基本类型值均包装为 `MiniJavaObject`，一次 `a+b` 涉及两次拆箱 + 一次新分配。循环内每次递增 `i` 都创建新对象，GC 压力大

为小型整数（-128~127）引入对象池，类似 `Integer.valueOf()`。循环中的计数器和数组索引大多在此范围，命中率高。这一思路也可推广到 `boolean` 和常见字符

#### code examples

```java
public class MiniJavaObject {
    private static final int CACHE_MIN = -128, CACHE_MAX = 127;
    private static final MiniJavaObject[] INT_CACHE = new MiniJavaObject[CACHE_MAX - CACHE_MIN + 1];
    static {
        for (int i = CACHE_MIN; i <= CACHE_MAX; i++)
            INT_CACHE[i - CACHE_MIN] = new MiniJavaObject("int", i, true);
    }
    public static MiniJavaObject ofInt(int value) {
        if (value >= CACHE_MIN && value <= CACHE_MAX) return INT_CACHE[value - CACHE_MIN];
        return new MiniJavaObject("int", value, true);
    }
}
```

对应地，运算方法全部改用 `ofInt()` 工厂方法创建结果，而非直接 `new`：

```java
// TypeOperations 中的二元运算：所有 new MiniJavaObject("int", ...) 替换为 MiniJavaObject.ofInt(...)
case "int": {
    int left = MiniJavaObject.TypeUnit.toInteger(obj1);
    int right = MiniJavaObject.TypeUnit.toInteger(obj2);
    return MiniJavaObject.ofInt(MiniJavaObject.CalculateUnit.evaluateIntegerOperation(opType, left, right));
}
```

#### in-depth analysis

缓存命中时零分配，GC 压力显著降低。以 10 万次循环内整数累加为例：优化前产生约 10 万个临时 `MiniJavaObject`，触发多次 minor GC；优化后若累加值在 -128~127 范围内，几乎零分配，执行时间可缩短 30-50%。

**约束条件**：缓存对象必须不可变。当前 `MiniJavaObject` 的 `value` 字段在更新时是整体替换 `MiniJavaObject` 引用而非修改单个缓存对象的内容，因此安全。

### 类型标识符优化

#### theoretical basis

`type.equals("int")` 遍布热路径。`String.equals()` 每次逐字符比较，而类型是有限集合，可用整数表示

基本类型分配固定 ID（0~5），数组用 `ARRAY_FLAG | baseTypeId`，类类型用 `classRegistry` 序号 + `CLASS_FLAG`。`isInteger()` 用位运算实现。比较操作从 `String.equals()` 的逐字符比较降为单次整数相等判断

#### code examples

```java
class TypeId {
    static final int NULL = 0, INT = 1, CHAR = 2, BOOLEAN = 3, STRING = 4, VOID = 5;
    static final int ARRAY_FLAG = 0x100, CLASS_FLAG = 0x200;

    static boolean isInteger(int id) { return (id & 0xFF) == INT || (id & 0xFF) == CHAR; }
    static boolean isArray(int id)   { return (id & ARRAY_FLAG) != 0; }
}
```

对应修改热路径类型检查：

```java
// 优化前：getConversionCount 中大量 String.equals()
if (argType.equals(targetType)) return 0;                        // String.equals
if ("char".equals(argType) && "int".equals(targetType)) return 1; // 两次 String.equals

// 优化后：
if (argTypeId == targetTypeId) return 0;                          // int ==
if (argTypeId == TypeId.CHAR && targetTypeId == TypeId.INT) return 1; // int ==
```

#### in-depth analysis

单次类型比较从 String.equals 降至 int ==。在类型检查密集的代码（如表达式求值、类型转换、方法重载解析）中累积效果显著。每对象内存从 String 引用 + 堆内 String 对象（合计约 28 bytes）降至 int（4 bytes）

需维护 `typeId → 类型名称` 的映射表用于错误消息；类类型 ID 需在注册时动态分配，与固定 ID 范围隔离

### 符号表优化

#### theoretical basis

变量查找需逐层遍历 `List<Map<String, MiniJavaObject>>` 并在每层做 HashMap 查找，复杂度 O(depth × hash_lookup)。嵌套 3 层作用域中访问全局变量需 4 次 HashMap 查找，循环中此开销被放大

预处理阶段分析每个方法体的变量使用情况，为所有局部变量分配唯一连续的槽位索引。执行时用 `MiniJavaObject[] slots` 替代链式 HashMap，作用域进入/退出仅需压/弹一个 `maxSlot` 上下限。槽位分配在首次访问方法前完成（可融入类注册阶段），对运行时完全透明

#### code examples

```java
class MethodState {
    MiniJavaObject[] slots;
    int maxSlot;
    Stack<Integer> scopeLimitStack = new Stack<>();

    void pushScope() { scopeLimitStack.push(maxSlot); }
    void popScope()  { maxSlot = scopeLimitStack.pop(); }

    MiniJavaObject lookupVariable(int slotIndex) {
        if (slotIndex >= 0 && slotIndex < maxSlot) return slots[slotIndex];
        return null;
    }
}
// 调用处：MiniJavaObject result = ms.slots[ctx.slotIndex]; // O(1)
```

槽位分配（预处理阶段）：

```java
class SlotAllocator {
    private int nextSlot = 0;
    private final Stack<Integer> scopeStack = new Stack<>();

    void enterScope() { scopeStack.push(nextSlot); }

    int allocate(String varName) {
        int slot = nextSlot++;
        return slot; // 将此索引写入对应的 AST 节点
    }

    void exitScope() { nextSlot = scopeStack.pop(); } // 可选：回收槽位供后续复用
}
```

#### in-depth analysis

变量访问从 O(depth × hash) 降为 O(1) 数组索引，且数组访问具有良好的 CPU 缓存局部性（连续内存，cache line 友好）。作用域进入不再分配 HashMap（消除 `new HashMap<>()` 的开销），作用域退出不再触发 HashMap 的 GC 回收

需在解释执行前增加一次 AST 遍历进行槽位分配。但这次遍历仅做变量计数和索引分配，不涉及值计算，代价远小于后续执行中节省的累积查找开销

### 方法分派缓存

#### theoretical basis

每次方法调用都需递归收集候选方法、逐一计算参数转换代价。`collectInstanceMethods()` 沿继承链递归并创建新 ArrayList，`findBestByConversion()` 对每个候选遍历所有参数计算转换计数。循环中的同一调用点重复执行完整解析。

为每个类预计算签名→MethodInfo 的映射（含继承），调用时 O(1) 查表。在类注册完成后一次构建，覆盖所有继承关系

在 AST 调用节点中缓存上次解析结果。MiniJava 是静态类型语言，同一调用点的接收者类型可静态确定，单态 IC 足够，无需多态缓存

#### code examples

```java
class ClassInfo {
    Map<String, MethodInfo> vtable;

    void buildVTable(Map<String, ClassInfo> classRegistry) {
        vtable = new HashMap<>();
        if (parentName != null) vtable.putAll(classRegistry.get(parentName).vtable);
        for (MethodInfo mi : methods)
            vtable.put(mi.name + ":" + String.join(",", mi.paramTypes), mi);
    }
}
// 调用时：MethodInfo target = ci.vtable.get(signature); // O(1) 替代完整重载解析
```

内联缓存示意：

```java
class CachedCallSite {
    String signature;            // 预计算的签名字符串
    MethodInfo cachedMethod;     // 上次解析结果

    MethodInfo resolve(MiniJavaObject receiver, Map<String, ClassInfo> classRegistry) {
        if (cachedMethod != null) return cachedMethod;              // IC 命中
        ClassInfo ci = classRegistry.get(receiver.type);
        cachedMethod = ci.vtable.get(signature);                    // IC 未命中：查虚表
        if (cachedMethod == null) RuntimeError.error();
        return cachedMethod;
    }
}
```

#### in-depth analysis

首次调用从 O(hierarchy × args) 降至 O(1)（虚表查表）；后续调用同样 O(1)（IC 命中），且省去 HashMap 查找开销。对于循环中反复调用同一方法（如 `for(...) { obj.m(); }`）的场景，加速效果尤为明显，预计方法调用密集的程序可获得 30-60% 整体提速。

MiniJava 不支持高级 Java 特性，不需要考虑反射等复杂场景

### 静态分析优化

#### theoretical basis

Tree-walking 解释器逐节点执行 AST，不做任何跨节点的分析优化。然而许多优化机会可以在预处理阶段通过数据流分析识别，无需修改解释器核心逻辑

- 循环不变量外提
- 死代码消除
- 常量折叠

#### code examples

循环不变量识别与外提：

```java
// 预处理：遍历 for 条件表达式，标记不变量
Set<String> loopModifiedVars = collectModifiedVars(ctx.statement(0)); // 循环体内被赋值的变量
if (!referencesAny(conditionExpr, loopModifiedVars)) {
    // 条件表达式不依赖循环变体 → 标记为不变量
    markAsInvariant(conditionExpr);
}

// 执行时：不变量在循环外求值一次
MiniJavaObject invariantCondition = evaluateInvariants(conditionExpr);
while (true) {
    if (!TypeUnit.toBoolean(invariantCondition)) break;
    // ... 循环体 ...
}
```

常量折叠：

```java
// 预处理：自底向上遍历表达式树
MiniJavaObject folded = tryConstantFold(ctx.expression());
if (folded != null) {
    ctx.resolvedValue = folded;  // 将结果嵌入 AST 节点
    ctx.markFolded = true;       // 标记为已折叠
}
// 执行时：visitExpression 中先检查 ctx.markFolded，若为 true 直接返回 ctx.resolvedValue
```

#### in-depth analysis

静态分析优化的效果高度依赖程序特征：计算密集型程序（大量循环内计算、复杂表达式）受益最大；I/O 密集型程序受益有限。对于典型的算法类 MiniJava 程序（排序、矩阵运算等），循环不变量外提和常量折叠合计可带来 10-50% 的性能提升。

这些优化需要额外的预处理阶段（多遍 AST 遍历），但预处理本身仅做分析而不执行程序语义，代价远小于运行时节省的重复计算。同时预处理阶段的框架为未来更高级的优化（如方法内联、逃逸分析）奠定基础


## Conclusion

| 优化技术 | 核心思路 | 预期提升 |
| --- | --- | --- |
| 值表示优化 | 小型整数对象池，消除重复分配 | 30-50% |
| 类型标识符优化 | String → int，位运算替代 equals | 15-25% |
| 符号表扁平化 | HashMap 链 → 数组索引 O(1) | 20-40% |
| 方法分派缓存 | 虚表 + 内联缓存 | 30-60% |
| 静态分析优化 | 循环不变量外提、常量折叠、死代码消除 | 10-50% |
