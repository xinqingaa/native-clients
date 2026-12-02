cmake_minimum_required(VERSION 3.30.4)
project(harbor_chart_native LANGUAGES CXX)

add_library(harbor_chart_native SHARED chart_indicators.cpp)
set_target_properties(harbor_chart_native PROPERTIES
    CXX_STANDARD 17
    CXX_STANDARD_REQUIRED YES
    CXX_EXTENSIONS NO
)
# Kotlin 的双精度递推逐步舍入，禁止编译器合并乘加。
target_compile_options(harbor_chart_native PRIVATE -O3 -ffp-contract=off -fvisibility=hidden)
