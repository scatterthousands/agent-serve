package com.smartshop.mapper;

import com.smartshop.service.AuthService.User;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Optional;

/** 账号表访问。密码散列只出现在供登录使用的查询结果中。 */
@Mapper
public interface AuthMapper {
    record CredentialRow(long id, String email, String name, String role, boolean active, String passwordHash) {}

    @Select("""
            SELECT id, email, display_name AS name, role, active, password_hash
            FROM shop_user WHERE email = #{email}
            """)
    Optional<CredentialRow> findCredentialByEmail(@Param("email") String email);

    @Select("""
            SELECT id, email, display_name AS name, role, active
            FROM shop_user WHERE id = #{id} AND active = TRUE
            """)
    Optional<User> findEnabledById(@Param("id") long id);

    @Select("""
            SELECT id, email, display_name AS name, role, active
            FROM shop_user WHERE role IN ('SUPPORT', 'ADMIN') ORDER BY id
            """)
    List<User> findStaff();

    @Select("""
            SELECT id, email, display_name AS name, role, active
            FROM shop_user WHERE email = #{email}
            """)
    Optional<User> findByEmail(@Param("email") String email);

    @Select("""
            SELECT id, email, display_name AS name, role, active
            FROM shop_user WHERE id = #{id}
            """)
    Optional<User> findById(@Param("id") long id);

    @Select("SELECT id FROM shop_user WHERE email = #{email} AND role = 'ADMIN'")
    Optional<Long> findAdminId(@Param("email") String email);

    @Insert("""
            INSERT INTO shop_user(email, display_name, role, password_hash)
            VALUES (#{email}, #{name}, #{role}, #{passwordHash})
            """)
    int insertUser(@Param("email") String email, @Param("name") String name,
                   @Param("role") String role, @Param("passwordHash") String passwordHash);

    @Insert("""
            INSERT INTO shop_user(id, email, display_name, role, password_hash)
            VALUES (#{id}, #{email}, #{name}, #{role}, #{passwordHash})
            """)
    int insertSeedUser(@Param("id") long id, @Param("email") String email, @Param("name") String name,
                       @Param("role") String role, @Param("passwordHash") String passwordHash);

    @Update("UPDATE shop_user SET active = #{active} WHERE id = #{id} AND role = 'SUPPORT'")
    int updateSupportActive(@Param("id") long id, @Param("active") boolean active);
}
