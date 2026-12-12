add_executable(unative_tests
    test_pipeline.cpp
)

target_link_libraries(unative_tests PRIVATE
    unative_core
)

add_test(NAME unative_pipeline_tests COMMAND unative_tests)
